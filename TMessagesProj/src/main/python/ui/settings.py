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

import random
import string
from dataclasses import dataclass, field
from typing import List, Callable, Any, Optional

from android.view import View
from org.telegram.ui.Components import UItem
from com.exteragram.messenger.plugins import PluginsConstants

@dataclass
class Switch:
    key: str
    text: str
    default: bool
    subtext: str = None
    icon: str = None
    on_change: Callable[[bool], None] = field(default=None, compare=False, repr=False)
    type: str = field(default=PluginsConstants.Settings.TYPE_SWITCH, init=False)
    on_long_click: Callable[[View], None] = field(default=None, compare=False, repr=False)
    link_alias: str = None


@dataclass
class Selector:
    key: str
    text: str
    default: int
    items: List[str]
    icon: str = None
    on_change: Callable[[int], None] = field(default=None, compare=False, repr=False)
    type: str = field(default=PluginsConstants.Settings.TYPE_SELECTOR, init=False)
    on_long_click: Callable[[View], None] = field(default=None, compare=False, repr=False)
    link_alias: str = None


@dataclass
class Input:
    key: str
    text: str
    default: str = ""
    subtext: str = None
    icon: str = None
    on_change: Callable[[str], None] = field(default=None, compare=False, repr=False)
    type: str = field(default=PluginsConstants.Settings.TYPE_INPUT, init=False)
    on_long_click: Callable[[View], None] = field(default=None, compare=False, repr=False)
    link_alias: str = None


@dataclass
class Text:
    text: str
    subtext: str = None
    icon: str = None
    accent: bool = False
    red: bool = False
    on_click: Callable[[View], None] = field(default=None, compare=False, repr=False)
    create_sub_fragment: Callable[[], List[Any]] = field(default=None, compare=False, repr=False)
    type: str = field(default=PluginsConstants.Settings.TYPE_TEXT, init=False)
    on_long_click: Callable[[View], None] = field(default=None, compare=False, repr=False)
    link_alias: str = None


@dataclass
class Header:
    text: str
    type: str = field(default=PluginsConstants.Settings.TYPE_HEADER, init=False)


@dataclass
class Divider:
    text: str = None
    type: str = field(default=PluginsConstants.Settings.TYPE_DIVIDER, init=False)


@dataclass
class EditText:
    key: str
    hint: str
    default: str = ""
    multiline: bool = False
    max_length: int = 256
    mask: str = None
    on_change: Callable[[str], None] = field(default=None, compare=False, repr=False)
    type: str = field(default=PluginsConstants.Settings.TYPE_EDIT_TEXT, init=False)



@dataclass
class Custom:
    type: str = field(default=PluginsConstants.Settings.TYPE_CUSTOM, init=False)
    item: UItem = field(default=None, compare=False, repr=False)
    view: View = field(default=None, compare=False, repr=False)
    factory: Any = field(default=None, compare=False, repr=False)
    factory_args: Any = field(default=None, compare=False, repr=False)
    on_click: Callable[[View], None] = field(default=None, compare=False, repr=False)
    on_long_click: Callable[[View], None] = field(default=None, compare=False, repr=False)
    create_sub_fragment: Callable[[], List[Any]] = field(default=None, compare=False, repr=False)
    link_alias: str = None

    def __post_init__(self):
        if self.item is None and self.view is None and self.factory is None:
            raise ValueError("Either item or view or factory must be provided")

        if self.item and not isinstance(self.item, UItem):
            raise ValueError(f"item must be an instance of UItem, but got {self.item.__class__.__name__}")

        if self.view and not isinstance(self.view, View):
            raise ValueError(f"view must be an instance of View, but got {self.view.__class__.__name__}")


class SimpleSettingFactory:
    def __init__(
        self,
        create_view: callable,
        bind_view: callable,
        *,
        is_clickable: bool = False,
        is_shadow: bool = False,
        create_item: Optional[callable] = None,
        on_click: Optional[callable] = None,
        on_long_click: Optional[callable] = None,
        attached_view: Optional[callable] = None,
        equals: Optional[callable] = None,
        content_equals: Optional[callable] = None,
    ):
        self.create_view = create_view
        self.bind_view = bind_view
        self.is_clickable = is_clickable
        self.is_shadow = is_shadow
        self.create_item = create_item
        self.on_click = on_click
        self.on_long_click = on_long_click
        self.attached_view = attached_view
        self.equals = equals
        self.content_equals = content_equals
        

    def release(self):
        self.create_view = self.bind_view = self.create_item = None

    def __call__(self, *args, create_sub_fragment=None, link_alias=None):
        return Custom(factory=self, factory_args=args, link_alias=link_alias,
                      create_sub_fragment=create_sub_fragment)
