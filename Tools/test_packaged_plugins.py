"""Run host tests against the exact Python bytecode bundled by Chaquopy."""
import io
import pathlib
import sys
import tempfile
import zipfile

src = pathlib.Path(sys.argv[1])
with tempfile.TemporaryDirectory() as directory:
    if src.suffix == ".apk":
        with zipfile.ZipFile(src) as apk:
            src = io.BytesIO(apk.read("assets/chaquopy/app.imy"))
    with zipfile.ZipFile(src) as payload:
        payload.extractall(directory)
        print(len(payload.namelist()), "entries")
    __file__ = str(pathlib.Path(__file__).with_name("test_plugins.py"))
    test = pathlib.Path(__file__).read_text("utf8")
    exec(compile(test.replace('sdk = root / "TMessagesProj/src/main/python"', 'sdk = pathlib.Path(directory)'), __file__, 'exec'))
