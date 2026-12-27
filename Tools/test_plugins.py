"""Host SDK smoke test. Java/Android classes are simulated, ART hooks require a device."""
import sys, pathlib, tempfile, json
root = pathlib.Path(__file__).resolve().parents[1]
sdk = root / "TMessagesProj/src/main/python"
third = root / "third_party/extera"
sys.path.insert(0,str(third))
import stubs
stubs.SRC = sdk
stubs.install()
import com.exteragram.messenger.plugins as plugin_api
plugin_api.PluginsConstants = PluginsConstants = stubs.Stub()
PluginsConstants.SEND_MESSAGE_HOOK = 'send_message_hook'
import cat_plugins as host
import client_utils
from base_plugin import HookResult, HookStrategy
from ui.bulletin import BulletinHelper
from types import SimpleNamespace
with tempfile.TemporaryDirectory() as tmp:
    (pathlib.Path(tmp)/"plugin_settings.json").write_text("{}")
    host.init(tmp, stubs.Stub())
    for file in [root/'examples/CatogramDemo.plugin',third/'partial_hooks_demo.plugin']:
        meta = json.loads(host.inspect_file(str(file)))
        pid = meta['id']
        host.load(str(file),pid)
        obj = host.active[pid]
        if pid == 'catogram_demo':
            messages = []
            BulletinHelper.show_info = messages.append
            for place in ('CHAT_ACTION_MENU','MESSAGE_CONTEXT_MENU','MAIN_MENU'):
                item, = json.loads(host.menu(place))
                host.click(pid,item[1],None,None,0,0)
            assert len(messages)==3 and messages[0].startswith('✓')
            assert json.loads(host.settings(pid))[0]['value']
            host.change(pid,0,'false')
            assert not json.loads(host.settings(pid))[0]['value']
            obj.add_hook("TestRequest")
            obj.pre_request_hook = lambda name, account, request: HookResult(strategy=HookStrategy.MODIFY, request="request-modified")
            assert host.before_request(0, "TestRequest", "request") == "request-modified"
            obj.post_request_hook = lambda name, account, response, error: HookResult(strategy=HookStrategy.MODIFY, response="response-modified", error="error-modified")
            assert host.after_request(0, "TestRequest", "response", "error") == ["response-modified", "error-modified"]
            obj.add_on_send_message_hook()
            obj.on_send_message_hook = lambda account, params: HookResult(strategy=HookStrategy.CANCEL)
            assert host.before_send(0,"test") is None
            obj.remove_hook("send_message_hook")
            assert host.before_send(0,"test") == "test"
            obj.add_hook("TL_updateNewMessage")
            obj.on_update_hook = lambda name, account, update: HookResult(strategy=HookStrategy.MODIFY, update="changed")
            assert host.update("TL_updateNewMessage",0,"old",False) == "changed"
            assert host.update("TL_updateOther",0,"old",False) == "old"
        else:
            assert obj.star_name(SimpleNamespace(proceed=lambda:'A')) == '✦ A'
            assert obj.more_views(SimpleNamespace(proceed=lambda:12)) == 120
        host.event('RESUME')
        host.unload(pid)
        assert not host.active
        print(pid,'OK')
    file = root/'examples/CatogramDemo.plugin'
    host.load(str(file),'catogram_demo')
    assert not json.loads(host.settings('catogram_demo'))[0]['value']
    host.unload('catogram_demo')
    assert not json.loads(host.menu('MAIN_MENU'))
    probe = pathlib.Path(tmp)/'never.plugin'
    probe.write_text('__id__ = "never"\n__name__ = "Never"\nraise RuntimeError("only on enable")')
    assert json.loads(host.inspect_file(str(probe)))['id'] == 'never'
    assert json.loads(host.inspect_file(str(probe)))['_archive'] is False
    try:
        host.load(str(probe),'never')
    except RuntimeError:
        assert not host.active
    else:
        raise AssertionError('Plugin failure not reported')
    print('settings, events, disabled import and failure cleanup OK')



    import zipfile
    import elyxcore.assets
    elyxcore.assets.File = type("JavaFile", (), {})
    archive = pathlib.Path(tmp)/'demo.plugin'
    archive.write_bytes((root/'examples/CatplugDemo.elyx').read_bytes())
    assert json.loads(host.inspect_file(str(archive)))['_archive'] is True
    host.load(str(archive),'elyx_demo')
    assert 'Catogram' in host.active['elyx_demo'].title
    assert json.loads(host.menu('PROFILE_ACTION_MENU'))
    host.unload('elyx_demo')
    assert not list(pathlib.Path(tmp).glob('catplug-*'))
    print('elyx OK')
    import io, cat_archive, elyxcore.utils
    import requests, bs4, yaml, packaging
    for lib in (requests, bs4, yaml, packaging):
        assert pathlib.Path(lib.__file__).is_relative_to(sdk), lib.__file__
    assert bs4.BeautifulSoup("<p>OK</p>", "html.parser").p.text == "OK"
    def make_package(pid, value, bad=None):
        target = pathlib.Path(tmp)/(pid+'.elyx')
        wheel = io.BytesIO()
        with zipfile.ZipFile(wheel, 'w') as w:
            w.writestr(zipfile.ZipInfo(bad or "local_lib/__init__.py"), 'VALUE = '+repr(value))
        with zipfile.ZipFile(target,'w') as z:
            z.writestr('refmap.yml','metainfo: meta.json\nwheels: vendor')
            z.writestr('meta.json',json.dumps({'__id__': pid, '__name__':pid}))
            z.writestr('vendor/local_lib-1-py3-none-any.whl',wheel.getvalue())
            z.writestr('helper.py','from elyx import metainfo\nfrom local_lib import VALUE\nresult = metainfo["id"], VALUE')
            z.writestr('main.py','''from base_plugin import BasePlugin
import helper
from elyx import import_module
class Local(BasePlugin):
    def on_plugin_load(self):
        assert import_module("helper") is helper
        self.result = helper.result
''')
        return str(target)
    for pid, val in [('one',1),('two',2)]:
        file = make_package(pid,val)
        host.load(file,pid)
        assert host.active[pid].result == (pid,val)
    assert 'helper' not in sys.modules and 'local_lib' not in sys.modules
    host.unload('one')
    assert host.active['two'].result == ('two',2)
    host.unload('two')
    assert not cat_archive.packages
    for bad in ['../bad', '/absolute', 'folder/../../bad', 'C:/bad']:
        file = make_package('bad',0,bad)
        try:
            host.load(file,'bad')
        except ValueError:
            assert not host.active and not cat_archive.packages
        else:
            raise AssertionError(bad)
        with zipfile.ZipFile(file,'a') as z:
            z.writestr(zipfile.ZipInfo(bad), 'no')
        try:
            host.inspect_file(file)
        except ValueError:
            pass
        else:
            raise AssertionError(bad)
    try:
        cat_archive.safe_name(r"a\b")
    except ValueError:
        pass
    else:
        raise AssertionError("backslash")
    assert not list(pathlib.Path(tmp).glob("catplug-*"))
    elyxcore.utils.mvel_execute = lambda s, ctx: ctx["dialog_id"] == 10
    assert host.visible(SimpleNamespace(condition="dialog_id == 10"),dict(dialog_id=10))
    assert not host.visible(SimpleNamespace(condition="dialog_id == 10"),dict(dialog_id=11))
    print("vendor imports, module isolation, wheels, path checks and conditional dispatch OK")
    from ui.settings import Text, Switch, Divider
    obj = None
    host.load(str(root/'examples/CatogramDemo.plugin'), 'catogram_demo')
    obj = host.active['catogram_demo']
    obj.create_settings = lambda:[Text("Sub", create_sub_fragment=lambda:[Divider('Group'),Switch('test_nested','Toggle',False)])]
    assert json.loads(host.settings(obj.id))[0]['kind'] == 'Section'
    assert json.loads(host.settings(obj.id,0))[0]['kind'] == 'Header'
    host.change(obj.id,1,"true")
    assert json.loads(host.settings(obj.id,-2))[1]['value'] is True
    host.unload(obj.id)
    import ui.alert
    print("nested settings and dialog imports OK")
    from file_utils import FilesController
    from extera_utils.classes import java_subclass
    cls = FilesController
    # Exercise the actual in-process file registry.
    host.load(str(root/'examples/CatogramDemo.plugin'), 'catogram_demo')
    obj = host.active['catogram_demo']
    info = cls.FileInfo(ext='test', on_click=lambda args: None)
    obj.add_file_hook(info)
    assert 'test' in cls._FilesController__config
    host.unload(obj.id)
    assert not cls._FilesController__config
    print("file handler registry and cleanup OK")


    from intents import IntentsManager as IM
    from base_plugin import IntentHookType
    from ui.settings import SimpleSettingFactory
    pid = 'catogram_demo'
    host.load(str(root/'examples/CatogramDemo.plugin'),pid)
    obj = host.active[pid]
    calls = []
    obj.pre_request_hook = lambda *a: HookResult(strategy=HookStrategy.CANCEL)
    assert host.before_request(0,'TestRPC','original') == 'original'
    obj.add_hook('Test',True,9)
    assert host.before_request(0,'TestRPC','original') is None
    obj.post_request_hook = lambda *a: HookResult(strategy=HookStrategy.MODIFY_FINAL,response='ok')
    assert host.after_request(0,'TestRPC',None,'old') == ['ok',None]
    obj.remove_hook('Test')
    assert host.after_request(0,'TestRPC',None,'old') == [None,'old']
    uri = SimpleNamespace(getScheme=lambda:'tg',getHost=lambda:'demo',getPath=lambda:'/open/42',getQuery=lambda:'q=hello')
    intent = SimpleNamespace(getData=lambda:uri,getFlags=lambda:2,getCategories=lambda:['cat'],getType=lambda:'text/plain',getAction=lambda:'VIEW')
    with host.lifecycle.plugin_context(pid):
        first = obj.add_intent_hook(IM.HandlerInfo(lambda: calls.append('removed')),IntentHookType.BEFORE)
        obj.add_intent_hook(IM.HandlerInfo(lambda num,q: calls.append((num,q)),scheme='tg',host='demo',path='/open/{num}',required_path_args_names=['q'],whitelist_flags=[2],blacklist_flags=[4],type='text/plain',categories=['cat']),IntentHookType.BEFORE)
        obj.add_intent_hook(IM.HandlerInfo(lambda: calls.append('after')),IntentHookType.AFTER)
        obj.remove_intent_hook(first.handler_id)
        obj.add_file_hook(cls.FileInfo(ext='TXT',on_click=lambda args:calls.append(args.file_name)))
    assert not host.dispatch_intent(intent,'before')
    assert calls == [('42','hello')],calls
    intent.getFlags=lambda:6
    host.dispatch_intent(intent,'before')
    host.dispatch_intent(intent,'after')
    assert calls == [('42','hello'),'after']
    msg=SimpleNamespace(getDocumentName=lambda:'file.txt', getFileName=lambda:'8432001.bin')
    assert host.open_file(None,msg,None,None)
    assert calls[-1]=='file.txt'
    view=object()
    factory=SimpleSettingFactory(lambda *a:view,lambda v,i,*a:calls.append(i.value),create_item=lambda p,s,args:SimpleNamespace(value=args[0]))
    obj.create_settings=lambda:[factory('bound',link_alias='Preview')]
    assert json.loads(host.settings(pid))[0]['kind']=='Custom'
    fragment=SimpleNamespace(getCurrentAccount=lambda:0,getClassGuid=lambda:3,getParentActivity=lambda:None,getResourceProvider=lambda:None)
    assert host.custom_view(pid,0,fragment,None) is view and calls[-1]=='bound'
    host.unload(pid)
    assert not host.open_file(None,msg,None,None)
    host.dispatch_intent(intent,'after')
    assert calls[-1]=='bound' and not IM._IntentsManager__handlers
    print('RPC filters, cancellation, intent phases, file dispatch, custom view and unload OK')
    demo = str(root/'examples/CatogramCompatibility.plugin')
    pid = json.loads(host.inspect_file(demo))['id']
    host.load(demo,pid)
    assert [row['kind'] for row in json.loads(host.settings(pid))] == ['Switch','Custom']
    uri.getHost=lambda:'catogramcheck'
    uri.getPath=lambda:'/test'
    uri.getQuery=lambda:'demo=1'
    assert host.dispatch_intent(intent,'before')
    assert host.open_file(None,SimpleNamespace(getFileName=lambda:'demo.catcheck'),None,None)
    host.unload(pid)
    assert not host.dispatch_intent(intent,'before')
    print("compatibility demo OK")
