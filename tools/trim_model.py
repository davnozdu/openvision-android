"""Makes the small model for commands quicker on the phone: leaves only the pieces of words that Russian phrases, the names of
the commands and their texts can need. For every piece of an answer the engine goes through the whole vocabulary, and of
its 262 thousand pieces most are of other languages: more than half of the file.

A phrase is cut into the same pieces as before, for all that it could be cut into are kept.

    pip install numpy; PYTHONPATH=.llama/gguf-py python3 tools/trim_model.py model.gguf small.gguf
"""
import re
import sys

import numpy as np
from gguf import GGUFReader, GGUFValueType, GGUFWriter

NORMAL = 1
# Phrases come in small Russian and Latin letters, see ModelAnswer.plain; the system part has the rest.
KEPT = re.compile(r"[▁ а-яА-ЯёЁ]+|[a-zA-Z]{1,2}|[▁ \n\t0-9!-/:-@\[-`{-~«»—–…№]+")
# English words are few in such phrases. The commoner a piece, the smaller its number.
ENGLISH = re.compile(r"[▁ ]?[a-zA-Z]+")
COMMON = 40_000
# Rarer ones that the commands and the apps are made of.
WORDS = set("""HH blu bluetooth gm gmail sot spotify telegram usb whatsapp wifi alarm battery brightness calculator calls flashlight fri inders meeting mute
    notifications recent recorder reminder sms thu translator unread youtube instagram chrome google iphone android samsung viber signal zoom gemini chatgpt""".split())

source, target = sys.argv[1:]
old = GGUFReader(source)
key = "tokenizer.ggml."
pieces = [bytes(p).decode("utf-8") for f in [old.fields[key + "tokens"]] for p in (f.parts[i] for i in f.data)]
kinds = old.fields[key + "token_type"].contents()
wanted = {p for i, (p, k) in enumerate(zip(pieces, kinds)) if k == NORMAL and (KEPT.fullmatch(p) or p.lstrip("▁ ") in WORDS or i < COMMON and ENGLISH.fullmatch(p))}
# A word is put together from its parts, so those must be there too.
parts = {p[a:b] for p in wanted for a in range(len(p)) for b in range(a + 1, len(p) + 1)}
kept = [i for i, (p, k) in enumerate(zip(pieces, kinds)) if (p in parts if k == NORMAL else not re.fullmatch(r"<unused\d+>", p))]
place = {was: now for now, was in enumerate(kept)}
print(f"{len(pieces)} pieces, {len(kept)} kept")

new = GGUFWriter(target, old.fields["general.architecture"].contents())
for name, field in old.fields.items():
    if name.startswith("GGUF.") or name == "general.architecture":
        continue
    value = field.contents()
    kind = field.types[0]
    if kind == GGUFValueType.ARRAY:
        if len(value) == len(pieces):
            value = [value[i] for i in kept]
        elif name == key + "merges":
            raise SystemExit("a vocabulary with merges is not supported")
        new.add_key_value(name, value, kind, field.types[-1])
        continue
    if name.startswith(key) and name.endswith("_token_id"):
        if value not in place:
            print("left out:", name)
            continue
        value = place[value]
    elif name.endswith(".vocab_size"):
        value = len(kept)
    new.add_key_value(name, value, kind)
for t in old.tensors:
    data = t.data
    if len(pieces) in t.shape:
        assert data.shape[0] == len(pieces), t.name
        data = np.ascontiguousarray(data[kept])
        print("cut:", t.name, t.tensor_type.name)
    new.add_tensor(t.name, data, raw_dtype=t.tensor_type)
new.write_header_to_file()
new.write_kv_data_to_file()
new.write_tensors_to_file()
new.close()
