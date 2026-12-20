#!/usr/bin/env python3
import os
import sys
from pathlib import Path

def escape(value):
    out = []
    for i, ch in enumerate(value):
        if ch == "\\":
            out.append("\\\\")
        elif ch == " " and i == 0:
            out.append("\\ ")
        elif ch in "\t\n\r\f":
            out.append({"\t": "\\t", "\n": "\\n", "\r": "\\r", "\f": "\\f"}[ch])
        elif " " <= ch <= "~":
            out.append(ch)
        else:

            data = ch.encode("utf-16-be")
            for j in range(0, len(data), 2):
                out.append("\\u%04x" % int.from_bytes(data[j:j + 2], "big"))
    return "".join(out)

def signing_lines(store_file, store_password, key_alias, key_password):
    values = [("pocketslicer.releaseStoreFile", store_file),
              ("pocketslicer.releaseStorePassword", store_password),
              ("pocketslicer.releaseKeyAlias", key_alias),
              ("pocketslicer.releaseKeyPassword", key_password)]
    return [f"{key}={escape(value)}" for key, value in values]

def main(argv=None):
    argv = sys.argv[1:] if argv is None else argv
    if len(argv) != 2:
        print("usage: signing_properties.py <gradle.properties> <keystore>", file=sys.stderr)
        return 2
    props, store = Path(argv[0]), argv[1]
    try:
        values = [os.environ[name] for name in
                  ("RELEASE_STORE_PASSWORD", "RELEASE_KEY_ALIAS", "RELEASE_KEY_PASSWORD")]
    except KeyError as e:
        print(f"signing_properties: {e.args[0]} is not set", file=sys.stderr)
        return 1
    props.parent.mkdir(parents=True, exist_ok=True)
    with props.open("a", encoding="ascii") as f:
        f.write("\n" + "\n".join(signing_lines(store, *values)) + "\n")
    return 0

if __name__ == "__main__":
    sys.exit(main())
