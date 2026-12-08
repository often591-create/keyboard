import os, subprocess, tempfile
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
O = os.path.join(ROOT, 'app/src/main/assets/')
os.makedirs(O, exist_ok=True)
tmp = tempfile.mkdtemp()
def clone(url, name):
    d = os.path.join(tmp, name)
    subprocess.check_call(['git', 'clone', '--depth', '1', url, d])
    return d
chew = clone('https://github.com/chewing/libchewing-data', 'chewing')
occ = clone('https://github.com/BYVoid/OpenCC', 'opencc')
D = os.path.join(chew, 'dict/chewing/')
rows = {}
for fn in ['tsi.csv', 'word.csv']:
    for line in open(D + fn, encoding='utf8'):
        if line.startswith('#') or not line.strip():
            continue
        p = line.rstrip('\n').split(',')
        if len(p) < 3:
            continue
        ph, fr, zy = p[0], p[1], p[2]
        try:
            fr = int(fr)
        except ValueError:
            continue
        if not zy.strip():
            continue
        rows[(ph, zy)] = max(rows.get((ph, zy), 0), fr)
with open(O + 'dict.tsv', 'w', encoding='utf8') as f:
    for (ph, zy), fr in rows.items():
        f.write(f"{ph}\t{fr}\t{zy}\n")
print(len(rows), 'dict rows')
OC = os.path.join(occ, 'data/dictionary/')
n = 0
with open(O + 't2s.tsv', 'w', encoding='utf8') as f:
    for fn in ['TSCharacters.txt', 'TSPhrases.txt']:
        for line in open(OC + fn, encoding='utf8'):
            a = line.rstrip('\n').split('\t')
            if len(a) < 2:
                continue
            f.write(f"{a[0]}\t{a[1].split()[0]}\n")
            n += 1
print(n, 't2s rows')
