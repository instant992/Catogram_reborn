# This is the source code of the exteraGram plugins SDK.
#
# We do not and cannot prevent the use of our code,
# but be respectful and credit the original author.
#
# Copyright @exteraGram, 2022-2026
#
# Licensed under the GNU GPL v. 3 or later, with the additional terms
# in ADDITIONAL_TERMS.md at the root of the repository.

import traceback
from extera_utils.lifecycle import bind
from android.view import View
from android.util import Log
from org.telegram.messenger import AndroidUtilities
from java import dynamic_proxy
from java.lang import Runnable
from extera_utils.lifecycle import bind_task

def log(message):
    Log.d("CatogramPlugin", str(message))

class _Task(dynamic_proxy(Runnable)):
    def __init__(self, fn):
        super().__init__()
        self.fn = fn
    def run(self):
        self.fn()

class OnClickListener(dynamic_proxy(View.OnClickListener)):
    def __init__(self, fn: callable):
        super().__init__()
        self._fn = bind(fn)

    def onClick(self, _view):
        try:
            self._fn(_view)
        except Exception as e:
            log(f"Error in onClick listener: {e}\n{traceback.format_exc()}")


class OnLongClickListener(dynamic_proxy(View.OnLongClickListener)):
    def __init__(self, fn: callable):
        super().__init__()
        self._fn = bind(fn)

    def onLongClick(self, _view):
        try:
            result = self._fn(_view)
            return True if result is None else bool(result)
        except Exception as e:
            log(f"Error in onLongClick listener: {e}\n{traceback.format_exc()}")
            return False


def run_on_ui_thread(func: callable, delay=0):
    callback = bind_task(func, once=True)
    runnable = R(callback)
    try:
        AndroidUtilities.runOnUIThread(runnable, delay)
        callback.set_cancel(lambda: AndroidUtilities.cancelRunOnUIThread(runnable))
    except BaseException:
        callback.cancel()
        raise
    return callback


_LEGACY_LOG_CHUNK_BYTES = 3800


def copy_to_clipboard(text: str):
    if AndroidUtilities.addToClipboard(text):
        from ui.bulletin import BulletinHelper
        BulletinHelper.show_copied_to_clipboard()


R = _Task
