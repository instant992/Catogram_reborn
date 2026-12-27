# This is the source code of the exteraGram plugins SDK.
#
# We do not and cannot prevent the use of our code,
# but be respectful and credit the original author.
#
# Copyright @exteraGram, 2022-2026
#
# Licensed under the GNU GPL v. 3 or later, with the additional terms
# in ADDITIONAL_TERMS.md at the root of the repository.

import secrets
from dataclasses import dataclass, field
from typing import Optional, Callable
from enum import Enum
from java.io import File
from android.app import Activity
from android.graphics.drawable import Drawable
from org.telegram.messenger import MessageObject
from org.telegram.ui.ActionBar import BaseFragment
from extera_utils import lifecycle

class FilesController:
    __config = {}
    __m = {}
    SUPPORT_ICONS = False
    DIRECT_FILE_ICONS = False

    class Place(Enum):
        UNKNOWN = 1
        ChatActivity = 2
        FilteredSearchView = 3
        SharedMediaLayout = 4
        SearchDownloadsContainer = 5
        ChannelAdminLogActivity = 6

    @dataclass
    class FileInfo:
        ext: str
        on_click: Callable[["FilesController.OnClickArgs"], None] = field(compare=False, repr=False)
        whitelist_places: list["FilesController.Place"] = field(default_factory=list, kw_only=True)
        blacklist_places: list["FilesController.Place"] = field(default_factory=list, kw_only=True)
        get_icon: Optional[Callable[[], Drawable]] = field(default=None, compare=False, repr=False, kw_only=True)
        _icid: int = field(default=-1, init=False, repr=False, compare=False)

        def __post_init__(self):
            if self.whitelist_places and self.blacklist_places:
                raise ValueError("Cannot use whitelist_places with blacklist_places together")

            if self.get_icon and not FilesController.SUPPORT_ICONS:
                raise ValueError("Custom file icons are not supported by this app version")

    @dataclass
    class OnClickArgs:
        place: "FilesController.Place"
        file: File = field(compare=False, repr=False)
        file_name: str
        message: MessageObject = field(compare=False, repr=False)
        activity: Activity = field(compare=False, repr=False)
        parent_fragment: Optional[BaseFragment] = field(default=None, compare=False, repr=False)

    class ExtensionAlreadyRegistered(Exception):
        def __init__(self, ext: str):
            super().__init__(f"The file extension '{ext}' is already in use.")

    class ExtensionNotRegistered(Exception):
        def __init__(self, ext: str):
            super().__init__(f"The file extension '{ext}' is not registered.")

    class SecretInvalid(Exception):
        def __init__(self, ext: str, secret: str):
            super().__init__(f"Provided secret '{secret}' for extension '{ext}' is invalid.")

    @classmethod
    def register(cls, file_info):
        ext = file_info.ext.lower().lstrip(".")
        if not ext or ext in cls.__config:
            raise cls.ExtensionAlreadyRegistered(ext)
        file_info.ext = ext
        scope = lifecycle.capture_scope(file_info.on_click)
        file_info.owner = scope.plugin_id if scope else None
        cls.__config[ext] = file_info
        secret = cls.__m[ext] = secrets.token_hex(16)
        if scope:
            def cleanup():
                if cls.__m.get(ext) == secret:
                    cls.unregister(ext, secret)
            scope.register_cleanup(cleanup)
        return secret

    @classmethod
    def unregister(cls, ext, secret):
        ext = ext.lower().lstrip(".")
        if ext not in cls.__config:
            raise cls.ExtensionNotRegistered(ext)
        if cls.__m[ext] != secret:
            raise cls.SecretInvalid(ext, secret)
        del cls.__config[ext], cls.__m[ext]

    @classmethod
    def dispatch(cls, file, message, activity, fragment):
        name = getattr(message, "getDocumentName", lambda: "")() or message.getFileName() or ""
        info = cls.__config.get(name.rsplit(".", 1)[-1].lower())
        if not info:
            return False
        place = cls.Place.__members__.get(fragment.getClass().getSimpleName() if fragment else "", cls.Place.UNKNOWN)
        if (info.whitelist_places and place not in info.whitelist_places) or place in info.blacklist_places:
            return False
        with lifecycle.plugin_context(info.owner):
            info.on_click(cls.OnClickArgs(place, file, name, message, activity, fragment))
        return True
