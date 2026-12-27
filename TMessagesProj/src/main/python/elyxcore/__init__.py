# This is the source code of the exteraGram plugins SDK.
#
# We do not and cannot prevent the use of our code,
# but be respectful and credit the original author.
#
# Copyright @exteraGram, 2022-2026
#
# Licensed under the GNU GPL v. 3 or later, with the additional terms
# in ADDITIONAL_TERMS.md at the root of the repository.

"""Public API for structured Elyx plugins.

Plugin code should import supported symbols from ``elyx``::

    from elyx import Asset, Assets, SettingsController, Strings

Plugin-bound values are resolved at runtime and remain available in the same
facade::

    from elyx import assets, metainfo, refmap, settings, strings

Runtime modules whose names start with an underscore are implementation details
and may change without preserving import compatibility.
"""

from __future__ import annotations

from typing import Any

from android.view import View
from java.lang import Runnable as JavaRunnable
from org.telegram.messenger import Utilities

from elyxcore.assets import (
    Asset,
    AssetNotFoundException,
    Assets,
    AssetsDirNotFoundException,
)
from elyxcore.localization import Strings
from elyxcore.settings import SettingsController
from elyxcore.utils import LazyDict, gen, gen2, mvel_execute



def __getattr__(name):
    callbacks = {"OnClickListener": (View.OnClickListener, "onClick"),
                 "Runnable": (JavaRunnable, "run"), "Callback": (Utilities.Callback, "run"),
                 "Callback2": (Utilities.Callback2, "run"), "Callback3": (Utilities.Callback3, "run"),
                 "CallbackReturn": (Utilities.CallbackReturn, "run", True)}
    if name not in callbacks:
        raise AttributeError(name)
    return gen(*callbacks[name])
