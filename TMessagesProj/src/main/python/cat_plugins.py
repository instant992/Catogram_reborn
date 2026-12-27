"""Catogram's local .plugin host for the exteraGram Python SDK."""
import json
import re
import sys
import types
import os
import zipfile
import cat_archive
import _sdk_version
from extera_utils import lifecycle
from extera_utils.metadata_parser import get_metadata
from base_plugin import BasePlugin, AppEvent, HookStrategy
import plugin_settings
from com.exteragram.messenger.plugins import PluginsController

controller = PluginsController.getInstance()
active = {}

def init(path, preferences):
    cat_archive.remove_stale(path)
    plugin_settings.init(path, preferences)
    _sdk_version.SafeModeImporter.I = True

def inspect_file(path):
    archive = zipfile.is_zipfile(path)
    if not archive and os.path.getsize(path) > 2097152:
        raise ValueError("2 MiB")
    meta = cat_archive.unpack(path)[0] if archive else get_metadata(path)
    if not re.fullmatch(r'[a-zA-Z0-9_][a-zA-Z0-9_.-]{0,63}', meta.get('id', '')):
        raise ValueError('id')
    if not isinstance(meta.get('name'), str) or not 1 <= len(meta['name'].strip()) <= 96:
        raise ValueError('name')
    if not archive:
        with open(path, encoding='utf8') as f:
            compile(f.read(), path, 'exec')
    meta["_archive"] = archive
    return json.dumps(meta, ensure_ascii=False)

def unload(pid):
    plugin = active.pop(pid, None)
    try:
        if plugin:
            plugin._invoke_plugin_unload()
    finally:
        controller.stop(pid)
        lifecycle.stop(pid)
        BasePlugin._cleanup(pid)
        cat_archive.cleanup('cat_plugin_' + pid.encode().hex())

def load(path, pid):
    metadata = json.loads(inspect_file(path))
    if pid != metadata['id']:
        raise ValueError('id')
    if pid in active:
        unload(pid)
    lifecycle.begin(pid)
    controller.begin(pid)
    module = types.ModuleType('cat_plugin_' + pid.encode().hex())
    module.__file__ = path
    sys.modules[module.__name__] = module
    try:
        with lifecycle.plugin_context(pid):
            if zipfile.is_zipfile(path):
                cat_archive.Package(path, pid, module)
            with open(module.__file__, 'rb') as f:
                exec(compile(f.read(), module.__file__, 'exec'), module.__dict__)
            cls = next(v for v in vars(module).values() if isinstance(v, type)
                       and v is not BasePlugin and issubclass(v, BasePlugin) and (v.__module__ == module.__name__ or v.__module__.startswith(module.__name__ + ".")))
            plugin = cls()
            for field in ('id', 'name', 'author', 'version', 'description', 'icon'):
                setattr(plugin, field, metadata.get(field, ''))
            plugin._menus = {}
            plugin._events = {}
            plugin.enabled = True
            active[pid] = plugin
            plugin.on_plugin_load()
            plugin.initialized = True
            plugin.on_app_event(AppEvent.START)
    except BaseException:
        unload(pid)
        raise

def event(name):
    for pid, plugin in list(active.items()):
        try:
            with lifecycle.plugin_context(pid):
                plugin.on_app_event(AppEvent[name])
        except BaseException:
            pass

def listeners(name):
    matches = []
    for pid, plugin in list(active.items()):
        priorities = [priority for key, (partial, priority) in list(plugin._events.items())
                      if name == key or partial and key in name]
        if priorities:
            matches.append((max(priorities), pid, plugin))
    return sorted(matches, key=lambda match: -match[0])

def before_request(account, name, request):
    result_obj = request
    for _, pid, plugin in listeners(name):
        try:
            with lifecycle.plugin_context(pid):
                result = plugin.pre_request_hook(name, account, result_obj)
                if result and result.strategy == HookStrategy.CANCEL: return None
                if not result or result.strategy == HookStrategy.DEFAULT: continue
                if result.request is not None: result_obj = result.request
                if result and result.strategy == HookStrategy.MODIFY_FINAL: break
        except BaseException: continue
    return result_obj

def after_request(account, name, response, error):
    response_obj, error_obj = response, error
    for _, pid, plugin in listeners(name):
        try:
            with lifecycle.plugin_context(pid):
                result = plugin.post_request_hook(name, account, response_obj, error_obj)
                if not result or result.strategy == HookStrategy.DEFAULT:
                    continue
                if result.strategy == HookStrategy.CANCEL:
                    return [None, None]
                if result.response is not None or result.error is not None:
                    response_obj, error_obj = result.response, result.error
                if result.strategy == HookStrategy.MODIFY_FINAL:
                    break
        except BaseException:
            continue
    return [response_obj, error_obj]

def dispatch_intent(intent, phase):
    from intents import IntentsManager
    return bool(IntentsManager.dispatch(intent, phase))

def before_send(account, params):
    for pid, plugin in sorted(list(active.items()), key=lambda pair: -pair[1]._events.get('send_message_hook', (False,0))[1]):
        if 'send_message_hook' not in plugin._events:
            continue
        try:
            with lifecycle.plugin_context(pid):
                result = plugin.on_send_message_hook(account, params)
                if result and result.strategy == HookStrategy.CANCEL:
                    return None
                if result and result.strategy in (HookStrategy.MODIFY, HookStrategy.MODIFY_FINAL):
                    if result.params is not None:
                        params = result.params
                    if result.strategy == HookStrategy.MODIFY_FINAL:
                        break
        except BaseException:
            continue
    return params

def update(name, account, obj, group):
    for _, pid, plugin in listeners(name):
        try:
            with lifecycle.plugin_context(pid):
                fn = plugin.on_updates_hook if group else plugin.on_update_hook
                result = fn(name, account, obj)
                if result and result.strategy == HookStrategy.CANCEL:
                    return None
                if result and result.strategy in (HookStrategy.MODIFY, HookStrategy.MODIFY_FINAL):
                    replacement = result.updates if group else result.update
                    if replacement is not None:
                        obj = replacement
                    if result.strategy == HookStrategy.MODIFY_FINAL:
                        break
        except BaseException:
            continue
    return obj

def menu_context(fragment, message, dialog_id, account):
    ctx = dict(fragment=fragment, dialog_id=dialog_id, account=account, current_account=account)
    if message is not None:
        ctx.update(message=message, message_object=message)
    if fragment is not None:
        ctx["context"] = fragment.getParentActivity()
        controller = fragment.getMessagesController()
        if dialog_id > 0 and dialog_id < 2**32:
            from java.lang import Long
            ctx.update(userId=dialog_id, user_id=dialog_id, user=controller.getUser(Long(dialog_id)),
                       userFull=controller.getUserFull(dialog_id))
        elif dialog_id < 0:
            from java.lang import Long
            ctx.update(chatId=-dialog_id, chat_id=-dialog_id, chat=controller.getChat(Long(-dialog_id)),
                       chatFull=controller.getChatFull(-dialog_id))
    return {k:v for k,v in ctx.items() if v is not None}

def visible(item, ctx):
    if not item.condition:
        return True
    try:
        from elyxcore.utils import mvel_execute
        return bool(mvel_execute(item.condition, ctx))
    except Exception:
        return False

def menu(location, fragment=None, message=None, dialog_id=0, account=0):
    rows = []
    ctx = None
    for pid, p in list(active.items()):
        for key, item in list(p._menus.items()):
            if item.menu_type.name == location or location == 'MAIN_MENU' and item.menu_type.name == 'DRAWER_MENU':
                if item.condition and ctx is None:
                    ctx = menu_context(fragment, message, dialog_id, account)
                with lifecycle.plugin_context(pid):
                    if visible(item, ctx):
                        rows.append([pid, key, item.text, item.priority])
    return json.dumps(sorted(rows, key=lambda x: -x[3]))

def click(pid, key, fragment, message, dialog_id, account):
    with lifecycle.plugin_context(pid):
        item = active[pid]._menus[key]
        ctx = menu_context(fragment, message, dialog_id, account)
        if visible(item, ctx):
            item.on_click(ctx)

def settings(pid, section=-1):
    p = active[pid]
    with lifecycle.plugin_context(pid):
        if section == -1:
            p._cat_page = p.create_settings
        elif section >= 0:
            p._cat_page = p._settings_cache[section].create_sub_fragment
        p._settings_cache = p._cat_page() or []
        rows = []
        for i, item in enumerate(p._settings_cache):
            kind = type(item).__name__
            if kind == 'Divider' and item.text:
                kind = 'Header'
            if kind in ('Text', 'Custom') and item.create_sub_fragment:
                kind = 'Section'
            if kind not in ('Input', 'EditText', 'Selector', 'Switch', 'Text', 'Header', 'Section', 'Custom'):
                continue
            value = p.get_setting(item.key, item.default) if hasattr(item, 'key') else None
            title = getattr(item, 'text', getattr(item, 'hint', ''))
            if kind in ('Custom', 'Section') and not title:
                title = item.link_alias or f'{p.name} · {i + 1}'
            rows.append(dict(index=i, kind=kind, title=title,
                             value=value, items=getattr(item, 'items', []), subtext=getattr(item, 'subtext', '') or '',
                             multiline=getattr(item, 'multiline', False), limit=getattr(item, 'max_length', 0)))
        return json.dumps(rows)

def change(pid, index, encoded):
    p = active[pid]
    with lifecycle.plugin_context(pid):
        item = p._settings_cache[index]
        if hasattr(item, 'key'):
            value = json.loads(encoded)
            p.set_setting(item.key, value)
            if item.on_change:
                item.on_change(value)
        elif getattr(item, 'on_click', None):
            item.on_click(None)

def clear(pid):
    plugin_settings.clear_settings(pid)


def open_file(file, message, activity, fragment):
    from cat_file_hooks import FilesController
    return FilesController.dispatch(file, message, activity, fragment)

def custom_view(pid, index, fragment, list_view):
    from android_utils import OnClickListener, OnLongClickListener
    from org.telegram.ui.Components import UItem
    with lifecycle.plugin_context(pid):
        plugin = active[pid]
        setting = plugin._settings_cache[index]
        item, view, factory = setting.item, setting.view, setting.factory
        click, long_click = setting.on_click, setting.on_long_click
        if factory is not None:
            if factory.create_item:
                item = factory.create_item(plugin, setting, setting.factory_args)
            else:
                item = UItem(0, False)
                item.object = setting.factory_args
            view = factory.create_view(fragment.getParentActivity(), list_view, fragment.getCurrentAccount(),
                                       fragment.getClassGuid(), fragment.getResourceProvider())
            factory.bind_view(view, item, False, None, list_view)
            if factory.on_click:
                click = lambda v: factory.on_click(plugin, item, v)
            if factory.on_long_click:
                long_click = lambda v: factory.on_long_click(plugin, item, v)
        elif view is None:
            view = item.view
        if view is None:
            raise ValueError("Custom setting requires a View or SimpleSettingFactory")
        if click:
            view.setOnClickListener(OnClickListener(click))
        if long_click:
            view.setOnLongClickListener(OnLongClickListener(long_click))
        return view
