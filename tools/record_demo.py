"""Cut the three-client smoke capture into a 20 fps demo. Only gameplay and Blick cues."""
from pathlib import Path
import sys
import subprocess
import numpy as np
import soundfile as sf
import imageio_ffmpeg

root=Path(__file__).resolve().parents[1]
src=root/"build/smoke"/sys.argv[1]
dest=root/"build/distributions"
dest.mkdir(exist_ok=True,parents=True)
fps=20
short="--short" in sys.argv[2:]
kind="highlights" if short else "demo"
if not (src/"finished").is_file() or (src/"finished").read_text().strip()!="PASS" or not all(
        (src/name).is_file() for name in ("concurrent","survival","body-return","guide","xaero-picked","dual","style")):
    raise RuntimeError("The recording must have passed multiplayer checks")
timeline=[tuple(map(int,l.split())) for l in (src/"timeline.txt").read_text().splitlines()]
sounds=[(int(line.split()[0]),line.split()[1]) for line in (src/"sounds.txt").read_text().splitlines()]
frames=[]
captions=[]
tracks=[]

def clip(label,phases,skip=0,tail=None,source="emoji"):
    if short and phases and phases[0] not in {100,150,102,109,110,112,114,132,10,183,76,80,30,140,144,126,160,170,173}:
        return
    begin=len(frames)
    if phases:
        indices=[idx for idx,phase in timeline if phase in phases][skip:tail]
        if not indices:raise RuntimeError(f"Missing clip {phases}")
        # Give the short UI gestures a readable pause at their final frame.
        for target in [18,47,49,57,56,59,62,67,69,81,82,95,96,24,99,103,105,112,115,117,130,133,141,143,145,155,181,183]:
            if any(timeline[i][1]==target for i in indices):
                hold=max(i for i in indices if timeline[i][1]==target)
                after=indices.index(hold)+1
                indices[after:after]=[hold]*(14 if short or target==18 else 21)
        for n,cue in sounds:
            if n in indices:tracks.append((begin+indices.index(n),cue))
        frames.extend(src/f"video-{i:04}.png" for i in indices)
    else:
        frames.extend(sorted(src.glob(f"{source}-[0-9][0-9][0-9][0-9].png"))[skip:tail])
    if len(frames)<=begin:raise RuntimeError("Empty clip: "+label)
    # Keep the caption long enough to read without changing the speed of gameplay.
    frames.extend([frames[-1]]*max(0, (39 if short else 46)-(len(frames)-begin)))
    captions.append((begin,len(frames),label))

clip("4000 格外  ·  按住 V 和左 Alt，开启队友环绕",[100,101])
clip("松开左 Alt  ·  一边看队友搭灯柱，一边挖煤和放木板",[150,151,152,153,154])
clip("窗外拖动  ·  绕到队友正面，滚轮推近",[102,103])
clip("将金框移到木板上  ·  点按 G 标记那个方块",[109,130],skip=7)
clip("松开左 Alt  ·  环绕角度保留，按 G 标记中心",[104,105])
clip("右键回到实况  ·  观察期间始终控制自己的角色",[106,107])
clip("小地图里右键队友头像  ·  固定实况小窗",[110,111])
clip("八向提示测试  ·  箭头避开两侧面板和准星",[155])
clip("小窗编辑时按 E  ·  转到小地图，松手恢复小窗",[156,157,158])
clip("按住 V 放大  ·  松手回到固定小窗",[112,113])
clip("固定小窗也能选点  ·  按住左 Alt 指向远处方块",[114,131])
clip("按住 G 划向撤退  ·  队友转头后落点保持不变",[132,133])
clip("队友栏  ·  左键切换，右键取消固定",[115])
clip("按 O 再按 C  ·  设置环绕帧率和本体受伤时的动作",[117])
clip("设置里点操作  ·  速查当前按键，滚轮翻页",[190,191])
clip("信号练习  ·  按住 G 划动试听，队友收不到信号",[192,193,194])
clip("表情页  ·  提示会跟随你实际绑定的按键",[195])
clip("近处按住 V 和左 Alt  ·  左键拖动环绕，滚轮推拉",[90,91,92,93])
clip("按住 V  ·  观察 4000 格外的队友，按等号键推近",[9,94,95])
clip("反斜杠键交换画面  ·  本体挖矿，队友实况移入小窗",[96,97,98])
clip("生存挖矿  ·  小窗显示挖掘进度，受伤后仍可放火把",[10,180,181,12,13,182])
clip("可选受伤切回  ·  本体回到全屏，按反斜杠键再看队友",[183,184])
clip("放好火把  ·  信号指向队友身边的木板",[25,26,27])
clip("按 N  ·  拖入横排多帧 PNG，预览动态表情",[24])
clip("长按表情键  ·  选中自定义表情，松开发送",[30,31])
clip("队友视角  ·  四帧表情在头顶循环播放",None,tail=65)
clip("拖入 GIF  ·  自动选帧，保留透明背景",[170])
clip("按 F 或右键收藏  ·  最多八个表情优先显示在首页",[175])
clip("点按表情键  ·  队友看到六帧星星动图",None,tail=52,source="gif")
clip("金色星标是收藏  ·  临时发送不改变默认表情",[173,174])
clip("立体信号  ·  旋转光环标出落点，颜色区分意图",[76,77,78,79])
clip("长按 G  ·  划向目标方向，松键发送",[80,81])
clip("滚轮切页  ·  13 枚原创信号图标",[82])
clip("按 O 再按 T  ·  潮汐、星云、余晖三套主题",[83,84,85])
clip("星云主题  ·  独立关闭光柱并精简动效",[86,87])
clip("按住 H  ·  右键队友跟踪，按 F 拖绘路线",[65,66,67])
clip("金色路线指引方向，绿色轨迹显示队友走过的路",[68])
clip("松开 H  ·  移动标记持续显示队友方位",[69])
clip("地图按 C  ·  拖动时间轴，回看队友倒下前的走位",[72,73,74])
clip("协作设置按 L  ·  拖动面板调整布局",[61,62])
clip("按住左 Alt  ·  拖动小窗，滚轮缩放，点击交换",[32,33,99])
clip("按住 H  ·  选中远处队友，再按 G 报点",[15,16,17,18,19])
clip("按住 H  ·  在左下角实况里直接选点",[140,141])
clip("按住左 Alt  ·  在小地图上选点，按 E 切换队友",[34,35,36,37,38,39])
clip("角落小地图  ·  在实况预览内选点发信号",[142,143])
clip("按 F 定位信号  ·  拖动地图，滚轮在指针下缩放",[160,161,162])
clip("单击标记  ·  G 向右快划发送正在路上，Q 归位",[163,164,166,165])
clip("Xaero 世界地图  ·  悬停头像查看队友实况",[21,22])
clip("Xaero 世界地图  ·  移入预览按 G 标记远处地形",[144,145])
clip("两人同时观察  ·  各自转动镜头，互不干扰",[120,121])
clip("开启 60 帧环绕  ·  左上角显示实测帧率、耗时和带宽",[126],skip=7)
clip("保持 V  ·  切换到相隔 8000 格的另一名队友",[43])
clip("队友生命垂危  ·  按住 R 临时查看",[44,45])
clip("松开 R 返回原视角，换队后自动停止共享",[46,47])
clip("队友点按 I  ·  确认收到协助请求",[49])
clip("队友按 Shift + I  ·  回应正赶来",[57])
clip("按 O  ·  设置共享范围、遇险定位和提示音量",[50],skip=3)
clip("危急提醒期间按住 H  ·  自动定位队友并预览实况",[55,56])
clip("按住左 Alt  ·  也能在小地图快速查看险情",[59])
assert captions and all(p.is_file() for p in frames)
metadata=src/f"{kind}-chapters.txt"
chapters=[";FFMETADATA1","title=Blick 0.10.0 · 同屏战术"]
for a,b,title in captions:
    chapters.extend(("[CHAPTER]",f"TIMEBASE=1/{fps}",f"START={a}",f"END={b}",f"title={title}"))
metadata.write_text("\n".join(chapters)+"\n",encoding="utf-8")
rate=44100
audio=np.zeros(len(frames)*rate//fps)
for frame,cue in tracks:
    samples,sr=sf.read(root/"src/main/resources/assets/blick/sounds"/(cue+".ogg"))
    assert sr==rate
    start=frame*rate//fps
    part=audio[start:start+len(samples)]
    part+=.78*samples[:len(part)]
sf.write(src/f"{kind}-track.wav",np.clip(audio,-.95,.95),rate)
filters=["pad=960:604:0:0:0x101c26","drawbox=x=0:y=540:w=960:h=2:color=0x78e9c2:t=fill"]
font=r"fontfile='C\:/Windows/Fonts/msyhbd.ttc'"
filters.append("drawtext="+font+":text='BLICK   0.10':x=24:y=564:fontsize=20:fontcolor=0x78e9c2")
filters.append("drawbox=x=151:y=555:w=1:h=34:color=0x355565:t=fill")
for idx,(a,b,text) in enumerate(captions,1):
    show=":enable='between(n,"+str(a)+","+str(b-1)+")'"
    filters.append("drawtext="+font+f":text='{idx:02}  /  {len(captions):02}':x=850:y=564:fontsize=17:fontcolor=0x9cbcca"+show)
    filters.append("drawbox=x=0:y=600:w="+str(round(960*idx/len(captions)))+":h=4:color=0x78e9c2:t=fill"+show)
    filters.append("drawtext="+font+":text='"+text+"':x=184:y=561:fontsize=22:fontcolor=0xeff8ff:enable='between(n,"+str(a)+","+str(b-1)+")'")
ffmpeg=imageio_ffmpeg.get_ffmpeg_exe()
movie=dest/f"Blick-0.10.0-{kind}.mp4"
graph=src/f"{kind}-filters.txt"
graph.write_text(",".join(filters),encoding="utf-8")
args=[ffmpeg,"-hide_banner","-loglevel","error","-y","-f","image2pipe","-vcodec","png",
      "-framerate",str(fps),"-i","-","-i",str(src/f"{kind}-track.wav"),"-f","ffmetadata","-i",str(metadata),
      "-map","0:v:0","-map","1:a:0","-map_metadata","2","-map_chapters","2","-filter_script:v",str(graph),
      "-c:v","libx264","-threads","4","-crf","17","-pix_fmt","yuv420p","-c:a","aac","-b:a","128k",
      "-movflags","+faststart",str(movie)]
with subprocess.Popen(args,stdin=subprocess.PIPE) as proc:
    for image in frames:proc.stdin.write(image.read_bytes())
    proc.stdin.close()
    if proc.wait():raise RuntimeError("Video encoding failed")
info=subprocess.run([ffmpeg,"-hide_banner","-i",str(movie)],capture_output=True).stderr.decode("utf-8","replace")
assert info.count("Chapter #")==len(captions) and "Video: h264" in info and "Audio: aac" in info
subprocess.run([ffmpeg,"-v","error","-xerror","-i",str(movie),"-f","null","-"],check=True)
if short:
    # Extract the frame matching the successful concurrent mining / placement check.
    sample=(src/"watch-build.png").read_bytes()
    start,end,_=captions[1]
    at=next((i for i in range(start,end) if frames[i].read_bytes()==sample),start+(end-start)//2)
    subprocess.run([ffmpeg,"-v","error","-y","-ss",str(at/fps),"-i",str(movie),
                    "-frames:v","1",str(dest/"Blick-0.10.0-preview.png")],check=True)
print(len(frames), "frames,", len(frames)/fps, "seconds,", len(tracks), "sound events,",len(captions),"chapters")
