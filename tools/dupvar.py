import re,sys
TYPE=r'(?:final\s+)?(?:int|float|double|boolean|long|byte|short|char|var|[A-Z][\w\.]*(?:<[^;=()]*?>)?)(?:\[\])*'
decl=re.compile(r'(?<![\w.])'+TYPE+r'\s+([a-z]\w*)\s*(?==|;|:(?!:))')
multi=re.compile(r',\s*([a-z]\w*)\s*=')
lam=re.compile(r'\(([\w\s,]*)\)\s*->')
for path in sys.argv[1:]:
    src=open(path).read()
    # 去掉字串、註解
    src=re.sub(r'//[^\n]*','',src); src=re.sub(r'/\*.*?\*/',lambda m:re.sub(r'[^\n]',' ',m.group(0)),src,flags=re.S)
    src=re.sub(r'"(?:\\.|[^"\\])*"','""',src)
    lines=src.split('\n')
    stack=[set()]  # scope stack of names
    depth_class=0
    for ln,line in enumerate(lines,1):
        # 處理每個字元的大括號，但先抓宣告
        names=[]; pending=[]
        forhdr=re.search(r'\bfor\s*\((.*?)[;:]',line)
        fornames=set()
        if forhdr:
            for m in decl.finditer(forhdr.group(1)+';'): fornames.add(m.group(1))
            for m in multi.finditer(forhdr.group(1)): fornames.add(m.group(1))
        for m in decl.finditer(line):
            (pending if m.group(1) in fornames else names).append(m.group(1))
        if names:
            for m in multi.finditer(line):
                if m.group(1) not in fornames: names.append(m.group(1))
        for m in lam.finditer(line):
            for q in m.group(1).split(','):
                q=q.strip().split()[-1] if q.strip() else ''
                if q: pending.append(q)
        def check(n, scopes):
            for sc in scopes:
                if n in sc:
                    print(f"{path}:{ln}: '{n}' 可能重複宣告"); return
        if len(stack)>=3:
            for n in names:
                check(n, stack[2:]); stack[-1].add(n)
            for n in pending: check(n, stack[2:])
        used=False
        for ch in line:
            if ch=='{':
                stack.append(set(pending) if not used else set()); used=True
            elif ch=='}':
                if len(stack)>1: stack.pop()
