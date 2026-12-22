"""Build a 60 fps side-by-side recording from two QA film directories.

Usage: py tools/compare_fps.py OLD_SESSION NEW_SESSION
Each session must contain film/frames.csv and the matching lossless BMPs or PNGs.
Frame selection is the last actual HUD presentation at or before the playback
time. No tweening, optical flow, synthetic camera movement or smoothing.
"""
import bisect
import csv
import subprocess
import sys
from pathlib import Path
import imageio_ffmpeg

root=Path(__file__).resolve().parents[1]
dest=root/"build/distributions"
dest.mkdir(parents=True,exist_ok=True)
out=dest/"Blick-0.10.0-FPS.mp4"
fps=60
old,new=[Path(d).resolve()/"film" for d in sys.argv[1:3]]
ff=imageio_ffmpeg.get_ffmpeg_exe()
clips=[
    ("fpp","fpp","第一视角","实时","60",5,1,600),
    ("orbit20","orbit60","独立环绕","实时","60",5,1,600),
    ("small","small","常驻小窗","实时","60",3,1,1300),
    ("fpp","fpp120","第一视角","半速回放","120",5,2,650),
    ("orbit20","orbit120","独立环绕","四分之一速回放","120",6,4,2100),
]

def timeline(directory,side):
    with (directory/"frames.csv").open(encoding="utf-8") as source:
        rows=list(csv.DictReader(source))
    seq=["ffconcat version 1.0"]
    for clip in clips:
        mode=clip[side]
        entries=[r for r in rows if r["mode"]==mode]
        times=[int(r["ms"]) for r in entries]
        assert times==sorted(times) and times[0]<=clip[7] and times[-1]>clip[7]+clip[5]*1000/clip[6]
        picked=[]
        for i in range(fps*clip[5]):
            t=clip[7]+i*1000/(clip[6]*fps)
            idx=bisect.bisect_right(times,t)-1
            path=directory/(entries[idx]["id"]+".bmp")
            if not path.is_file():path=path.with_suffix(".png")
            assert path.is_file()
            picked.append(idx)
            seq.extend(["file '"+path.as_posix().replace("'","'\\''")+"'","option framerate 60","duration 0.016667"])
        print(mode, len(set(picked)), "presentations in",len(picked),"output frames")
    file=new/f"stream-{side}.ffconcat"
    file.write_text("\n".join(seq)+"\n",encoding="utf-8")
    return ["-f","concat","-safe","0","-i",str(file)]

def label(text,x,y,sz,color,enable=""):
    return "drawtext=fontfile='C\\:/Windows/Fonts/msyhbd.ttc':text='"+text+f"':x={x}:y={y}:fontsize={sz}:fontcolor=0x{color}"+enable

teal="76E5C0"
cream="F1F6F4"
grey="94ABC0"
gold="F5C982"
graph=[
    "[0:v][1:v]hstack=inputs=2,pad=1920:744:0:112:0x0D1C27",
    "drawbox=x=958:y=112:w=4:h=540:color=0x0D1C27:t=fill",
    "drawbox=x=0:y=108:w=958:h=4:color=0x"+gold+":t=fill",
    "drawbox=x=962:y=108:w=958:h=4:color=0x"+teal+":t=fill",
    label("BLICK   0.9.0",38,38,33,cream),label("20 FPS 档","920-tw",38,33,gold),
    label("BLICK   0.10.0",998,38,33,cream),
    label("4000 格   /   双端实机录制","1880-tw",682,28,grey),
]
chapters=[";FFMETADATA1","title=Blick 0.10.0 · 远程实况帧率对比"]
cursor=0
for i,(_,_,scene,speed,rate,seconds,_,_) in enumerate(clips,1):
    end=cursor+seconds*fps
    active=f":enable='between(n,{cursor},{end-1})'"
    graph.extend([
        label(rate+" FPS 档","1880-tw",38,33,teal,active),
        label(f"{i:02}  /  {len(clips):02}",38,682,28,teal,active),
        label(scene,192,681,32,cream,active),
        label(speed,376,682,28,gold if speed!="实时" else grey,active)
    ])
    chapters+=["[CHAPTER]",f"TIMEBASE=1/{fps}",f"START={cursor}",f"END={end}",f"title={scene} · {rate} FPS · {speed}"]
    cursor=end

filters=new/"comparison.txt"
filters.write_text(",".join(graph)+"[movie]",encoding="utf-8")
meta=new/"chapters.txt"
meta.write_text("\n".join(chapters)+"\n",encoding="utf-8")
subprocess.run([ff,"-hide_banner","-loglevel","error","-y",*timeline(old,0),*timeline(new,1),
                "-f","ffmetadata","-i",str(meta),"-filter_complex_script",str(filters),
                "-map","[movie]","-map_metadata","2","-map_chapters","2","-an",
                "-t",str(cursor/fps),"-c:v","libx264","-preset","fast","-threads","6","-crf","17",
                "-pix_fmt","yuv420p","-movflags","+faststart",str(out)],check=True)
subprocess.run([ff,"-hide_banner","-loglevel","error","-y","-ss","6.3","-i",str(out),
                "-frames:v","1",str(out.with_suffix(".png"))],check=True)
print(out)
