"""Read Elyx packages without running plugin code. Imports stay local to each package."""
import builtins
import importlib
import importlib.machinery
import importlib.util
import json
import stat
import shutil
import sys
import tempfile
import types
import zipfile
from pathlib import Path

packages = {}

def remove_stale(path):
    # Only remove extraction directories left by a terminated app process.
    for folder in Path(path).glob("catplug-????????"):
        if not folder.is_symlink() and (folder / "ElyxPlugins").is_dir():
            shutil.rmtree(folder, ignore_errors=True)

def safe_name(name):
    if (not name or "\\" in name or ":" in name or "\x00" in name or
            any(part in ("", ".", "..") for part in name.split("/"))):
        raise ValueError(f"Invalid archive path: {name}")
    return name

def read_entries(z, budget, directory=None):
    files = set()
    for entry in z.infolist():
        name = safe_name(entry.filename.removesuffix("/"))
        budget[0] -= 1
        budget[1] -= entry.file_size
        if min(budget) < 0 or entry.file_size > 16 * 1024**2:
            raise ValueError("Archive exceeds 2048 entries or 48 MiB")
        if (name in files or stat.S_ISLNK(entry.external_attr >> 16)
                or name.endswith((".pyc", ".pyd", ".so")) or entry.flag_bits & 1
                or entry.compress_type not in (zipfile.ZIP_DEFLATED, zipfile.ZIP_STORED)):
            raise ValueError(f"Unsupported archive entry: {name}")
        files.add(name)
        if directory is not None and not entry.is_dir():
            target = directory / name
            target.parent.mkdir(parents=True, exist_ok=True)
            with target.open("xb") as out:
                out.write(z.read(entry))
    return files

def data(z, name):
    if z.getinfo(name).file_size > 262144:
        raise ValueError("Metadata exceeds 256 KiB")
    raw = z.read(name).decode("utf-8-sig")
    if name.endswith(".json"):
        obj = json.loads(raw)
    else:
        import yaml
        if any(isinstance(t, yaml.tokens.AliasToken) for t in yaml.scan(raw)):
            raise ValueError("YAML aliases are unsupported")
        obj = yaml.safe_load(raw)
    if not isinstance(obj, dict):
        raise ValueError(name)
    return obj

def unpack(path, directory=None):
    budget = [2048, 48 * 1024**2]
    with zipfile.ZipFile(path) as z:
        files = read_entries(z, budget, directory)
        def locate(key):
            return next((key + ext for ext in (".yaml", ".yml", ".json") if key + ext in files), None)
        ref = data(z, locate("refmap")) if locate("refmap") else {}
        for key in ("main", "metainfo", "strings", "assets", "wheels"):
            if key in ref:
                safe_name(ref[key].removesuffix("/"))
        meta = {k.strip("_"): v for k,v in data(z, ref.get("metainfo") or locate("metainfo") or "metainfo.json").items()}
        main = ref.get("main", "main.py")
        if z.getinfo(main).file_size > 2097152:
            raise ValueError("Main module exceeds 2 MiB")
        compile(z.read(main), main, "exec")
        strings = {}
        if ref.get("strings"):
            prefix = ref["strings"].rstrip("/") + "/"
            for name in sorted(files):
                sub = name.removeprefix(prefix)
                if name.startswith(prefix) and "/" not in sub and sub.endswith((".json",".yaml",".yml")):
                    lang = sub.split(".")[0].rpartition("_")[2] if "_" in sub else "en"
                    strings.setdefault(lang, {}).update(data(z, name))
        if directory is not None and ref.get("wheels"):
            for wheel in sorted((directory / ref["wheels"]).glob("*.whl")):
                if not wheel.name.endswith("-none-any.whl"):
                    raise ValueError(f"Expected pure Python wheel: {wheel.name}")
                with zipfile.ZipFile(wheel) as w:
                    read_entries(w, budget, directory / ".libs")
        return meta, ref, main, strings

class LocalLoader(importlib.machinery.SourceFileLoader):
    def exec_module(self, module):
        module.__builtins__ = packages[self.name.split(".")[0]].builtins
        super().exec_module(module)

class Finder:
    @staticmethod
    def find_spec(fullname, path=None, target=None):
        if path and fullname.partition(".")[0] in packages:
            spec = importlib.machinery.PathFinder.find_spec(fullname, path)
            if spec and isinstance(spec.loader, importlib.machinery.SourceFileLoader):
                spec.loader = LocalLoader(fullname, spec.origin)
            return spec

sys.meta_path.insert(0, Finder())

class Package:
    def __init__(self, path, pid, module):
        self.temp = tempfile.TemporaryDirectory(dir=Path(path).parent, prefix="catplug-")
        self.name = module.__name__
        packages[self.name] = self
        root = Path(self.temp.name) / "ElyxPlugins" / pid
        meta, ref, main, strings = unpack(path, root)
        module.__file__ = str(root / main)
        module.__package__ = self.name
        module.__path__ = list(dict.fromkeys(map(str, [(root/main).parent, root, root/".libs"])))
        self.paths = module.__path__
        self.builtins = dict(vars(builtins), __import__=self.import_hook)
        module.__builtins__ = self.builtins
        import elyxcore as sdk
        env = dict(settings=sdk.SettingsController(pid), metainfo=meta, refmap=ref, strings=sdk.Strings(strings))
        assets = root / ref.get("assets", "assets")
        if assets.is_dir():
            env["assets"] = sdk.Assets(assets)
        self.api = types.ModuleType("elyx")
        vars(self.api).update({k:v for k,v in vars(sdk).items() if not k.startswith("_")})
        vars(self.api).update(env, get_environment=lambda:env, import_module=self.import_module,
                              __getattr__=sdk.__getattr__)
        module.__dict__.update(env)

    def local(self, name):
        top = name.partition(".")[0]
        return top.isidentifier() and any((Path(p)/top).is_dir() or (Path(p)/(top+".py")).is_file() for p in self.paths)

    def import_module(self, name, package=None):
        if name == "elyx":
            return self.api
        if self.local(name):
            name = self.name + "." + name
        return importlib.import_module(name, package or self.name)

    def import_hook(self, name, globals=None, locals=None, fromlist=(), level=0):
        if not level and name == "elyx":
            return self.api
        if not level and self.local(name):
            mod = builtins.__import__(self.name+"."+name, globals, locals, fromlist or ("__name__",), 0)
            return mod if fromlist else sys.modules[self.name+"."+name.partition(".")[0]]
        return builtins.__import__(name, globals, locals, fromlist, level)

def cleanup(name):
    package = packages.pop(name, None)
    for key in list(sys.modules):
        if key == name or key.startswith(name+"."):
            sys.modules.pop(key, None)
    if package:
        for path in list(sys.path_importer_cache):
            if path.startswith(package.temp.name + "/") or path.startswith(package.temp.name + "\\"):
                sys.path_importer_cache.pop(path, None)
        package.temp.cleanup()
