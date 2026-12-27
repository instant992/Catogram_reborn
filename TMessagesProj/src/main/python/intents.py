# This is the source code of the exteraGram plugins SDK.
#
# We do not and cannot prevent the use of our code,
# but be respectful and credit the original author.
#
# Copyright @exteraGram, 2022-2026
#
# Licensed under the GNU GPL v. 3 or later, with the additional terms
# in ADDITIONAL_TERMS.md at the root of the repository.

import _sdk_version
_sdk_version.Z.c()


import inspect
import re
import secrets
import traceback
from contextlib import suppress
from dataclasses import dataclass, field
from typing import Callable, Optional
from urllib.parse import parse_qsl

from extera_utils import lifecycle
from android.content import Intent
from android.net import Uri

from android_utils import log


_PATH_ARG_RE = re.compile(r"\{([A-Za-z_][A-Za-z0-9_]*)}")


class IntentsManager:
    _AS = ["tg", "https", "http"]

    __handlers: dict[str, "IntentsManager._HandlerInfo"] = {}
    __hooks: list = []
    __jc = None
    __jfilter_cls = None

    @dataclass
    class HandlerInfo:
        callback: Callable
        scheme: Optional[str] = field(default=None)
        host: Optional[str] = field(default=None)
        path: Optional[str] = field(default=None)
        required_path_args_names: Optional[list[str]] = field(default=None)
        priority: Optional[int] = field(default=0)
        action: Optional[str] = field(default=None)
        whitelist_flags: Optional[list[int]] = field(default=None)
        blacklist_flags: Optional[list[int]] = field(default=None)
        type: Optional[str] = field(default=None)
        categories: Optional[list[str]] = field(default=None)

    @dataclass
    class _HandlerInfo:
        handler_id: str
        callback: Callable = field(compare=False, repr=False)
        hook_type: str
        priority: int = 0
        scheme: Optional[str] = None
        host: Optional[str] = None
        path: Optional[str] = None
        path_regex: Optional[str] = None
        required_path_args_names: tuple[str, ...] = field(default_factory=tuple)
        action: Optional[str] = None
        whitelist_flags: tuple[int, ...] = field(default_factory=tuple)
        blacklist_flags: tuple[int, ...] = field(default_factory=tuple)
        type: Optional[str] = None
        categories: tuple[str, ...] = field(default_factory=tuple)

    @dataclass
    class HandlerHandle:
        handler_id: str

        def unhandle(self):
            IntentsManager.unhandle(self.handler_id)

    class HandlerNotRegistered(Exception):
        def __init__(self, handler_id: str):
            super().__init__(f"Handler '{handler_id}' is not registered.")

    @staticmethod
    def parse(url: str) -> dict[str, str]:
        s1 = url.split("://", 1)
        if "://" not in url or len(s1) == 1:
            raise ValueError(f"Invalid uri: {url}")

        s2 = s1[1].split("/", 1)
        return {
            "scheme": s1[0],
            "host": s2[0],
        } | (
            {
                "path": s2[1]
            } if len(s2) > 1 else {}
        ) | (
            {
                "query": s1[1].split("?", 1)[1]
            } if "?" in s1[1] else {}
        )

    @classmethod
    def __normalize_path(cls, path: Optional[str]) -> Optional[str]:
        if path is None:
            return None

        path = str(path).strip()
        if not path:
            return None

        if not path.startswith("/"):
            path = "/" + path
        return path

    @classmethod
    def __build_path_regex(cls, path: Optional[str]) -> tuple[Optional[str], tuple[str, ...]]:
        if path is None:
            return None, ()

        result = []
        names = []
        last_index = 0
        for match in _PATH_ARG_RE.finditer(path):
            result.append(re.escape(path[last_index:match.start()]))
            result.append(r"[^/]+")
            names.append(match.group(1))
            last_index = match.end()

        result.append(re.escape(path[last_index:]))
        return "^" + "".join(result) + "$", tuple(names)

    @classmethod
    def __normalize_required_path_args_names(
        cls,
        required_path_args_names: Optional[list[str]],
    ) -> tuple[str, ...]:
        if required_path_args_names is None:
            return ()

        normalized = []
        for name in required_path_args_names:
            current = str(name).strip()
            if not current:
                continue
            if current not in normalized:
                normalized.append(current)

        return tuple(normalized)

    @classmethod
    def __normalize_flags(cls, flags: Optional[list[int]]) -> tuple[int, ...]:
        if flags is None:
            return ()

        normalized = []
        for flag in flags:
            current = int(flag)
            if current not in normalized:
                normalized.append(current)
        return tuple(normalized)

    @classmethod
    def __normalize_categories(cls, categories: Optional[list[str]]) -> tuple[str, ...]:
        if categories is None:
            return ()

        normalized = []
        for category in categories:
            current = str(category).strip()
            if current and current not in normalized:
                normalized.append(current)
        return tuple(normalized)

    @classmethod
    def __make_handler_info(
        cls,
        callback: Callable,
        *,
        hook_type: str,
        scheme: Optional[str] = None,
        host: Optional[str] = None,
        path: Optional[str] = None,
        required_path_args_names: Optional[list[str]] = None,
        action: Optional[str] = None,
        priority: Optional[int] = 0,
        whitelist_flags: Optional[list[int]] = None,
        blacklist_flags: Optional[list[int]] = None,
        type: Optional[str] = None,
        categories: Optional[list[str]] = None,
    ) -> "IntentsManager._HandlerInfo":
        normalized_path = cls.__normalize_path(path)
        path_regex, _ = cls.__build_path_regex(normalized_path)
        required_names = cls.__normalize_required_path_args_names(required_path_args_names)
        normalized_whitelist_flags = cls.__normalize_flags(whitelist_flags)
        normalized_blacklist_flags = cls.__normalize_flags(blacklist_flags)
        normalized_categories = cls.__normalize_categories(categories)

        return cls._HandlerInfo(
            handler_id=secrets.token_hex(16),
            callback=callback,
            hook_type=hook_type,
            priority=0 if priority is None else int(priority),
            scheme=None if scheme is None else str(scheme).strip().lower(),
            host=None if host is None else str(host).strip().lower(),
            path=normalized_path,
            path_regex=path_regex,
            required_path_args_names=required_names,
            action=None if action is None else str(action).strip(),
            whitelist_flags=normalized_whitelist_flags,
            blacklist_flags=normalized_blacklist_flags,
            type=None if type is None else str(type).strip(),
            categories=normalized_categories,
        )

    @classmethod
    def __extract_query_args(cls, data: Optional[Uri]) -> dict[str, str]:
        if data is None:
            return {}

        try:
            query = data.getQuery()
        except Exception:
            query = None

        if not query:
            return {}

        result = {}
        for key, value in parse_qsl(str(query), keep_blank_values=True):
            if key:
                result[key] = value
        return result

    @classmethod
    def __extract_path_args(cls, path_template: Optional[str], actual_path: Optional[str]) -> dict[str, str]:
        if not path_template or not actual_path:
            return {}

        template_parts = [part for part in path_template.split("/") if part]
        actual_parts = [part for part in str(actual_path).split("/") if part]
        if len(template_parts) != len(actual_parts):
            return {}

        result = {}
        for template_part, actual_part in zip(template_parts, actual_parts):
            match = _PATH_ARG_RE.fullmatch(template_part)
            if match:
                result[match.group(1)] = actual_part
            elif template_part != actual_part:
                return {}
        return result

    @classmethod
    def __build_callback_context(cls, info: "IntentsManager._HandlerInfo", intent: Intent) -> tuple[dict, list]:
        data = None
        with suppress(Exception):
            data = intent.getData()

        scheme = None
        host = None
        path = None
        with suppress(Exception):
            if data is not None:
                scheme = data.getScheme()
                host = data.getHost()
                path = data.getPath()

        action = None
        with suppress(Exception):
            action = intent.getAction()

        flags = 0
        with suppress(Exception):
            flags = int(intent.getFlags())

        type_value = None
        with suppress(Exception):
            type_value = intent.getType()

        categories = set()
        with suppress(Exception):
            raw_categories = intent.getCategories()
            if raw_categories is not None:
                categories = {str(category) for category in raw_categories if category is not None}

        query_args = cls.__extract_query_args(data)
        path_args = cls.__extract_path_args(info.path, path)

        named_context = {
            "intent": intent,
            "scheme": scheme,
            "host": host,
            "path": path,
            "query_args": query_args,
            "action": action,
            "flags": flags,
            "type": type_value,
            "categories": categories,
        }
        dynamic_context = {**path_args, **query_args}
        standard_args = [intent, scheme, host, path, query_args, action, flags, type_value, categories]
        return (dynamic_context | named_context), standard_args

    @classmethod
    def __invoke_handler_callback(cls, info: "IntentsManager._HandlerInfo", intent: Intent):
        callback = info.callback
        available, standard_args = cls.__build_callback_context(info, intent)
        signature = inspect.signature(callback)

        args = []
        kwargs = {}
        consumed_standard = set()
        bound_names = set()
        has_var_args = False
        has_var_kwargs = False

        for parameter in signature.parameters.values():
            if parameter.kind == inspect.Parameter.VAR_POSITIONAL:
                has_var_args = True
                continue
            if parameter.kind == inspect.Parameter.VAR_KEYWORD:
                has_var_kwargs = True
                continue

            if parameter.name not in available:
                continue

            value = available[parameter.name]
            bound_names.add(parameter.name)
            if parameter.name in ("intent", "scheme", "host", "path", "query_args", "action", "flags", "type", "categories"):
                consumed_standard.add(parameter.name)

            if parameter.kind in (
                inspect.Parameter.POSITIONAL_ONLY,
                inspect.Parameter.POSITIONAL_OR_KEYWORD,
            ):
                args.append(value)
            elif parameter.kind == inspect.Parameter.KEYWORD_ONLY:
                kwargs[parameter.name] = value

        if has_var_args:
            for name, value in zip(
                ("intent", "scheme", "host", "path", "query_args", "action", "flags", "type", "categories"),
                standard_args,
            ):
                if name not in consumed_standard:
                    args.append(value)

        if has_var_kwargs:
            for key, value in available.items():
                if key not in kwargs and key not in bound_names:
                    kwargs[key] = value

        return callback(*args, **kwargs)

    @classmethod
    def __install_handler(cls, info):
        scope = lifecycle.capture_scope(info.callback)
        info.owner = scope.plugin_id if scope else None
        cls.__handlers[info.handler_id] = info
        if scope:
            scope.register_cleanup(lambda: cls.__handlers.pop(info.handler_id, None))
        return cls.HandlerHandle(info.handler_id)

    @classmethod
    def new_global_before_handler(
        cls, info: HandlerInfo
    ) -> "IntentsManager.HandlerHandle":
        return cls.__install_handler(
            cls.__make_handler_info(
                info.callback,
                hook_type="before",
                scheme=info.scheme,
                host=info.host,
                path=info.path,
                required_path_args_names=info.required_path_args_names,
                priority=info.priority,
                action=info.action,
                whitelist_flags=info.whitelist_flags,
                blacklist_flags=info.blacklist_flags,
                type=info.type,
                categories=info.categories,
            )
        )

    @classmethod
    def new_global_after_handler(
        cls, info: HandlerInfo
    ) -> "IntentsManager.HandlerHandle":
        return cls.__install_handler(
            cls.__make_handler_info(
                info.callback,
                hook_type="after",
                scheme=info.scheme,
                host=info.host,
                path=info.path,
                required_path_args_names=info.required_path_args_names,
                priority=info.priority,
                action=info.action,
                whitelist_flags=info.whitelist_flags,
                blacklist_flags=info.blacklist_flags,
                type=info.type,
                categories=info.categories,
            )
        )

    @classmethod
    def dispatch(cls, intent, phase):
        for info in sorted(list(cls.__handlers.values()), key=lambda h: h.priority):
            if info.hook_type != phase or info.handler_id not in cls.__handlers:
                continue
            try:
                ctx, _ = cls.__build_callback_context(info, intent)
                if any(getattr(info, k) and getattr(info, k) != (ctx[k] or "").lower()
                       for k in ("scheme", "host")):
                    continue
                if info.path_regex and not re.fullmatch(info.path_regex, ctx["path"] or ""):
                    continue
                if info.action and info.action != ctx["action"]:
                    continue
                if info.type and info.type != ctx["type"]:
                    continue
                if not set(info.categories).issubset(ctx["categories"]):
                    continue
                if any(k not in ctx["query_args"] for k in info.required_path_args_names):
                    continue
                if any(not (ctx["flags"] & flag) for flag in info.whitelist_flags):
                    continue
                if any(ctx["flags"] & flag for flag in info.blacklist_flags):
                    continue
                with lifecycle.plugin_context(info.owner):
                    result = cls.__invoke_handler_callback(info, intent)
                    if phase == "before" and result is True:
                        return True
            except Exception:
                log("Intent plugin failed: " + traceback.format_exc())
        return False

    @classmethod
    def unhandle(cls, handler_id):
        if cls.__handlers.pop(handler_id, None) is None:
            raise cls.HandlerNotRegistered(handler_id)

    @classmethod
    def _stop(cls):
        cls.__handlers.clear()
