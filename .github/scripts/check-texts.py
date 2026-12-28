"""Falha se sobrar texto de tela fixo no Kotlin: ele precisa estar em strings.xml, nos dois idiomas.

O que não é tela fica de fora: registro (Log), mensagem de exceção, nome de animação e as
palavras que o reconhecimento de voz e o caderno de frases usam como dado.
"""
import glob
import re
import sys

def scan(s,i=0,end=None,out=None):
    n=len(s) if end is None else end
    while i<n:
        if s.startswith('//',i): i=s.find('\n',i); i=n if i<0 else i; continue
        if s.startswith('/*',i):
            d=1;i+=2
            while d and i<n:
                if s.startswith('/*',i): d+=1;i+=2
                elif s.startswith('*/',i): d-=1;i+=2
                else: i+=1
            continue
        if s[i]=="'":
            m=re.compile(r"'(\\u[0-9a-fA-F]{4}|\\.|[^\\])'").match(s,i); i=m.end() if m else i+1; continue
        if s[i]=='"':
            st=i; raw=s.startswith('"""',i); i+=3 if raw else 1
            parts=[];buf=''
            while True:
                if raw and s.startswith('"""',i):
                    while s.startswith('""""',i): buf+='"';i+=1
                    i+=3;break
                if not raw and s[i]=='"': i+=1;break
                if s[i]=='\\' and not raw:
                    if s[i+1]=='u': buf+=chr(int(s[i+2:i+6],16)); i+=6
                    else: buf+={'n':'\n','t':'\t','"':'"','\\':'\\','$':'$',"'":"'",'r':'\r','b':'\b'}[s[i+1]]; i+=2
                    continue
                if s.startswith('${',i):
                    d=1;j=i+2
                    # nested via scan of braces
                    k=j
                    while d:
                        if s[k]=='"': k=skip(s,k); continue
                        if s[k]=='{': d+=1
                        elif s[k]=='}': d-=1
                        k+=1
                    if buf: parts.append(buf);buf=''
                    parts.append(('expr',s[j:k-1],j,k-1))
                    i=k; continue
                m=re.compile(r'\$([A-Za-z_]\w*)').match(s,i)
                if m:
                    if buf: parts.append(buf);buf=''
                    parts.append(('expr',m[1],None,None)); i=m.end(); continue
                buf+=s[i]; i+=1
            if buf: parts.append(buf)
            if out is not None: out.append((st,i,parts,raw))
            continue
        i+=1
    return out
def skip(s,k):
    o=[]; 
    # usa scan num trecho: acha o fim do literal
    raw=s.startswith('"""',k); i=k+(3 if raw else 1)
    while True:
        if raw and s.startswith('"""',i): return i+3
        if not raw and s[i]=='"': return i+1
        if s[i]=='\\' and not raw: i+=2; continue
        if s.startswith('${',i):
            d=1;i+=2
            while d:
                if s[i]=='"': i=skip(s,i); continue
                if s[i]=='{': d+=1
                elif s[i]=='}': d-=1
                i+=1
            continue
        i+=1
ROOT = "app/src/main/kotlin"
NOT_SCREEN = re.compile(
    r"(Log\.\w\((TAG|\"\w+\"), |(?:IO|IllegalState)Exception\(|error\(|(?:check|require)\(.*\) \{ |[lL]abel = |@Deprecated\(|listOf\(MANUFACTURER, MODEL, )$"
)
# Listas de dados do NextVoice: nomes antigos das ações, palavras reconhecidas e traduções.
VOICE_DATA = re.compile(r"\b(enum class VoiceAction|fun parse\(|object Phrasebook)")
DATA = {"Android SDK built for", "Synand {}", "câmera", "%.1f×"}


def literals(s, start=0, end=None):
    found = []
    scan(s, start, end, found)
    for place, _, parts, _ in found:
        yield place, "".join(p if isinstance(p, str) else "{}" for p in parts)
        for p in parts:
            if not isinstance(p, str) and p[2] is not None:
                yield from literals(s, p[2], p[3])


def block_of(s, place):
    """O último bloco de dados aberto antes de [place], se ainda não fechou."""
    for m in VOICE_DATA.finditer(s):
        indent = re.search(r"[^\n]*\Z", s[:m.start()])[0]
        close = s.find("\n" + re.match(r" *", indent)[0] + "}", m.end())
        if m.start() < place < close:
            return True
    return False


bad = []
for path in sorted(glob.glob(ROOT + "/**/*.kt", recursive=True)):
    s = open(path, encoding="utf-8").read()
    for place, text in literals(s):
        if not re.search(r"[À-ÿ]|^[A-Z][a-z]+ [a-z{]|[a-z] (de|do|da|em|para|com|no|na|o|a) [a-z{]", text) or text in DATA:
            continue
        line = s[s.rfind("\n", 0, place) + 1:place]
        before = re.sub(r"\s*\n\s*", "", s[max(0, place - 80):place])
        if NOT_SCREEN.search(line) or NOT_SCREEN.search(before) or block_of(s, place):
            continue
        bad.append(f"{path}:{s.count(chr(10), 0, place) + 1}: {text}")
if bad:
    print("Texto fixo no código. Ponha em values/strings.xml e values-en/strings.xml:")
    print("\n".join(bad))
    sys.exit(1)
print("Nenhum texto de tela fixo no código.")
