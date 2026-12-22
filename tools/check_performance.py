"""Check actual presentation counters in a completed two-client benchmark."""
import argparse
import csv
from pathlib import Path
import re

def read(path):
    with path.open(encoding="utf-8-sig",newline="") as src:
        return list(csv.DictReader(src))

def require(condition,mode,message):
    if not condition:
        raise ValueError(f"{mode}: {message}")

def check(root,reverse=False,minimum=0.0,legacy=False):
    require((root/"finished").read_text().strip()=="PASS",root,"no passing marker")
    for suffix,expected in (("h","source" if reverse else "viewer"),("g","viewer" if reverse else "source")):
        marker=root/("bench-"+suffix)
        if marker.exists():
            meta=dict(row.split("=",1) for row in marker.read_text(encoding="utf-8").splitlines() if "=" in row)
            if "role" in meta:
                require(meta["role"]==expected,root,"wrong viewer, check --reverse")
                if meta.get("record")=="true":
                    print("Recording enabled. Use an independent run for performance comparisons.")
    host=read(root/"bench-Host.csv")
    guest=read(root/"bench-Guest.csv")
    require(host and len(host)==len(guest),root,"incomplete measurement")
    viewer,source=(guest,host) if reverse else (host,guest)
    print("profile            game  source   video     ms  gap95    Mb/s   yaw / frames")
    for v,s in zip(viewer,source):
        mode=v["mode"]
        require(mode==s["mode"],mode,"mismatched samples")
        require(int(s["frames"])==0 and float(s["new_fps"])==0,mode,"unexpected frames at source")
        count=int(v["frames"])
        game,other=float(v["render_fps"]),float(s["render_fps"])
        video=float(v["new_fps"])
        poses=int(v["distinct_yaw"])
        require(game>0 and other>0,mode,"no game renders")
        require(0<=poses<=count and video<=game+.01,mode,"more pictures than render slots")
        require(abs(count/8-video)<.006,mode,"incorrect 8 second FPS")
        if "full" in v:
            require(sum(int(v.get(k,0)) for k in ("full","medium","compact","tiny"))==count,mode,"unknown resolution")
        if mode=="idle":
            require(count==0 and float(v["payload_mbps"])==0,mode,"video when idle")
        else:
            require(count and 0<float(v["mean_latency_ms"])<=750,mode,"missing or expired pictures")
            require(float(v["payload_mbps"])>0 and float(v["rx_fps"])>0,mode,"no incoming video")
            if not mode.startswith("still"):
                require(poses>=.8*count,mode,"too few distinct camera poses")
            if "first_live_ms" in v:
                require(0<=int(v["first_live_ms"])<10500,mode,"no new request displayed")
            require(float(v["p50_gap_ms"])<=float(v["p95_gap_ms"])<=float(v["p99_gap_ms"])
                    <=float(v["longest_gap_ms"]),mode,"inconsistent gap percentiles")
            target=re.fullmatch(r"(?:fpp|orbit|small)(\d*)",mode)
            if target:
                fps=int(target.group(1) or (20 if legacy else 60))
                require(video<=fps+1,mode,"rate limit exceeded")
                require(video>=min(fps,game,other)*minimum,mode,"below requested ratio")
        print(f"{mode:16s} {game:6.2f}  {other:6.2f}  {video:6.2f}  {float(v['mean_latency_ms']):5.1f}  "
              f"{float(v['p95_gap_ms']):5.1f}  {float(v['payload_mbps']):6.2f}   {poses:4d} / {count}")

if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("session",type=Path)
    parser.add_argument("--reverse",action="store_true")
    parser.add_argument("--legacy",action="store_true",help="20 FPS default for 0.9.0 baselines")
    parser.add_argument("--minimum",type=float,default=0,help="optional local FPS ratio vs target and both game FPS")
    args=parser.parse_args()
    check(args.session,args.reverse,args.minimum,args.legacy)
