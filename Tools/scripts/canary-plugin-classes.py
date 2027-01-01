"""Check the SDK's statically named Java dependencies against the signed plugin DEX."""
import ast
from pathlib import Path
import re
import sys


def references():
    names = set()
    for path in Path("sdk_pysrc").rglob("*.py"):
        for node in ast.walk(ast.parse(path.read_text(encoding="utf-8"), str(path))):
            if isinstance(node, ast.ImportFrom) and node.module and node.module.startswith(("org.telegram.", "com.exteragram.")):
                names.update(node.module + "." + child.name for child in node.names if child.name != "*")
            if isinstance(node, ast.Call) and node.args and isinstance(node.args[0], ast.Constant):
                method = getattr(node.func, "id", None) or getattr(node.func, "attr", None)
                value = node.args[0].value
                if method in ("jclass", "find_class") and isinstance(value, str) and not value.startswith(("java.", "android.")):
                    names.add(value)
            if isinstance(node, ast.Attribute) and isinstance(node.value, ast.Name) and node.value.id == "TLRPC":
                names.add("org.telegram.tgnet.TLRPC$" + node.attr)
            if isinstance(node, ast.Constant) and isinstance(node.value, str) and re.fullmatch(r"TL_messageEntity\w+", node.value):
                names.add("org.telegram.tgnet.TLRPC$" + node.value)
    return names


def verify(classes):
    required = references()
    required.update(("org.telegram.tlgen.TLClassAliases", "com.chaquo.python.Reflector",
                     "org.telegram.tlgen.TLGen_User", "org.telegram.tlgen.TLGen_Chat",
                     "org.telegram.tlgen.TLGen_Peer_peerUser", "org.telegram.tlgen.TLMethod_messages_getHistory",
                     "org.telegram.tgnet.tl.TL_update", "org.telegram.tlgen.TLGen_Update_updateNewMessage"))
    aliases = {}
    for line in Path("Tools/old_method_names.txt").read_text(encoding="utf-8").splitlines():
        if not line.strip() or line.lstrip().startswith("#"):
            continue
        old, target = line.split()
        prefix = "org.telegram.tgnet." if old.startswith("TLRPC.") else "org.telegram.tgnet.tl."
        if "org.telegram.tlgen." + target in classes:
            aliases[prefix + old.replace(".", "$")] = "org.telegram.tlgen." + target
    if not classes:
        raise SystemExit("::error::No DEX class definitions found")
    print(f"::notice::Plugin DEX: {len(classes)} classes, {len(required)} required names, "
          f"{len(aliases)} mapped names with compiled targets, {len(classes.intersection(aliases))} original binary names")
    missing = required - classes
    for name in sorted(missing)[:10]:
        print("::error::Missing plugin dependency " + name)
    if missing:
        raise SystemExit(1)


if __name__ == "__main__":
    classes = {parts[-1] for line in sys.stdin if (parts := line.split()) and parts[0] == "C"}
    Path(sys.argv[1]).write_text("".join(name + "\n" for name in sorted(classes)), encoding="utf-8")
    verify(classes)
