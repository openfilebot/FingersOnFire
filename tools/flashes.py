#!/usr/bin/env python3
"""flashes.py rows.txt [frames a second]: counts large flashes on rendered frames, by WCAG 2.3.1.

A flash is a pair of opposite changes in relative luminance of a tenth or more at one place, where the darker side
is below 0.8. It is large when a quarter or more of a stretch of 341 by 256 on a view of 1024 by 768 goes through
it together: here, of any 11 by 6 cells of the 32 by 18 grid, within a tenth of a second. Three in any second are
allowed; more are not."""
import sys
rows=[[int(v)/100 for v in l.split()] for l in open(sys.argv[1]) if len(l.split())==576]
fps=float(sys.argv[2]) if len(sys.argv)>2 else 30
if not rows: sys.exit('no frames')
W,H=32,18
done=[[False]*(W*H) for _ in rows]   # a flash ends in this cell at this frame
for k in range(W*H):
    low=high=rows[0][k]; way=0; turns=0
    for t,r in enumerate(rows):
        x=r[k]
        if way<=0 and x>=low+.1 and low<.8: way=1; high=x; turns+=1
        elif way>=0 and x<=high-.1 and x<.8: way=-1; low=x; turns+=1
        else: high=max(high,x); low=min(low,x); continue
        if way>0: high=x
        else: low=x
        if turns>=2: done[t][k]=True; turns=0
near=max(1,round(fps/10))
most=0; where=None; count=0; largest=0
for y in range(H-5):
    for x in range(W-10):
        cells=[(y+j)*W+x+i for j in range(6) for i in range(11)]
        at=[]
        for t in range(len(rows)):
            n=sum(1 for c in cells if any(done[q][c] for q in range(max(0,t-near+1),t+1)))
            largest=max(largest,n/66)
            if n>=16.5 and (not at or t-at[-1]>=near): at.append(t)
        n=max([sum(1 for p in at if q<=p<q+fps) for q in at] or [0])
        if n>most: most=n; where=(x,y)
mean=sum(map(sum,rows))/len(rows)/W/H
print(f'{len(rows)/fps:.1f} s: at most {most} large flashes in any second'+(f' (area at {where[0]}, {where[1]} from the bottom left)' if where else '')+f'; largest part of an area flashing together {largest:.0%}; mean brightness {mean:.3f}')
sys.exit(1 if most>3 else 0)
