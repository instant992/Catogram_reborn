# This is the source code of the exteraGram plugins SDK.
#
# We do not and cannot prevent the use of our code,
# but be respectful and credit the original author.
#
# Copyright @exteraGram, 2022-2026
#
# Licensed under the GNU GPL v. 3 or later, with the additional terms
# in ADDITIONAL_TERMS.md at the root of the repository.

from __future__ import annotations

from typing import Any, Dict, List, Optional, overload
from java.util import Locale
from elyxcore.utils import LazyDict
class Strings(LazyDict):
    def __init__(self, all_strings: Dict[str, Dict]):
        super().__init__()
        self.all_strings = all_strings

    @staticmethod
    def get_current_language():
        return Locale.getDefault().getLanguage()

    def __getitem__(self, key):
        if key == "all_strings":
            return super().__getitem__(key)

        res = self.all_strings.get(self.get_current_language(),
                                   self.all_strings.get("en", self.all_strings)).get(key, None)
        if res is None:
            res = self.all_strings.get("en", self.all_strings).get(key, None)

        if res is None:
            return key

        return res

    def __setitem__(self, key, value):
        if key != "all_strings":
            raise RuntimeError("Strings are read-only")
        super().__setitem__(key, value)

    @overload
    def get(self, key: str) -> Any:
        ...

    # noinspection PyMethodOverriding
    @overload
    def get(self, key: str, default) -> Any:
        ...

    def get(self, key: str, default=None) -> Any:
        return self.get_with_locale(key, default)

    def get_with_locale(self, key: str, default=None, locale: str = None) -> Any:
        res = self.all_strings.get(locale or self.get_current_language(),
                                   self.all_strings.get("en", self.all_strings)).get(key, default)
        if res is None:
            if default is not None:
                return default

            res = self.all_strings.get("en", self.all_strings).get(key, default)

        if res is None:
            return key

        return res

    def __call__(self, key: str, *args, default: Optional[str] = None, locale: str = None, **kwargs):
        result = self.get_with_locale(key, default, locale)
        if isinstance(result, str) and (args or kwargs):
            result = result.format(*args, **kwargs)

        return result

    @staticmethod
    def pluralization_string(number: int, words: List[str]) -> str:
        if number % 10 == 1 and number % 100 != 11:
            return f"{number} {words[0]}"
        elif 2 <= number % 10 <= 4 and (number % 100 < 10 or number % 100 >= 20):
            return f"{number} {words[1]}"
        else:
            return f"{number} {words[2]}"

    def pluralize(self, number: int, key: str) -> str:
        return self.pluralization_string(number, self(key))


