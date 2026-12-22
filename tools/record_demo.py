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
timeline=[tuple(map(int,l.split())) for l in (src/"timeline.txt").read_text().splitlines()]
sounds=[(int(line.split()[0]),line.split()[1]) for line in (src/"sounds.txt").read_text().splitlines()]
frames=[]
captions=[]
tracks=[]

def clip(label,phases,skip=0,tail=None):
    begin=len(frames)
    if phases:
        indices=[idx for idx,phase in timeline if phase in phases][skip:tail]
        if not indices:return
        # Give the short UI gestures a readable pause at their final frame.
        for target in [18,47,49,57,56,59,62,67,69,81,82,95,96,24,99]:
            if any(timeline[i][1]==target for i in indices):
                hold=max(i for i in indices if timeline[i][1]==target)
                after=indices.index(hold)+1
                indices[after:after]=[hold]*(16 if target==18 else 24)
        for n,cue in sounds:
            if n in indices:tracks.append((begin+indices.index(n),cue))
        frames.extend(src/f"video-{i:04}.png" for i in indices)
    else:
        frames.extend(sorted(src.glob("emoji-*.png"))[skip:tail])
    if len(frames)>begin:captions.append((begin,len(frames),label))

clip("近处按住 V 和左 Alt  ·  左键拖动环绕，滚轮推拉",[90,91,92,93])
clip("按住 V  ·  观察 4000 格外的队友，按等号键推近",[9,94,95])
clip("反斜杠键交换画面  ·  本体挖矿，队友实况移入小窗",[96,97,98])
clip("再次交换  ·  看队友时继续用本体挖矿、放火把",[10,12,13,25,26,27])
clip("按 N  ·  拖入横排多帧 PNG，预览动态表情",[24])
clip("长按表情键  ·  选中自定义表情，松开发送",[30,31])
clip("队友视角  ·  四帧表情在头顶循环播放",None,tail=65)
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
clip("按住左 Alt  ·  在小地图上选点，按 E 切换队友",[34,35,36,37,38,39])
clip("Xaero 世界地图  ·  悬停头像查看队友实况",[21,22])
clip("保持 V  ·  按 [ 切换到另一名远程队友",[42,43])
clip("队友生命垂危  ·  按住 R 临时查看",[44,45])
clip("松开 R 返回原视角，换队后自动停止共享",[46,47])
clip("队友点按 I  ·  确认收到协助请求",[49])
clip("队友按 Shift + I  ·  回应正赶来",[57])
clip("按 O  ·  设置共享范围、遇险定位和提示音量",[50],skip=3)
clip("危急提醒期间按住 H  ·  自动定位队友并预览实况",[55,56])
clip("按住左 Alt  ·  也能在小地图快速查看险情",[59])
assert captions and all(p.is_file() for p in frames)
rate=44100
audio=np.zeros(len(frames)*rate//fps)
for frame,cue in tracks:
    samples,sr=sf.read(root/"src/main/resources/assets/blick/sounds"/(cue+".ogg"))
    assert sr==rate
    start=frame*rate//fps
    part=audio[start:start+len(samples)]
    part+=.78*samples[:len(part)]
sf.write(src/"track.wav",np.clip(audio,-.95,.95),rate)
filters=["pad=960:604:0:0:0x101c26","drawbox=x=0:y=540:w=960:h=2:color=0x78e9c2:t=fill"]
font=r"fontfile='C\:/Windows/Fonts/msyhbd.ttc'"
filters.append("drawtext="+font+":text='BLICK   0.8':x=24:y=564:fontsize=20:fontcolor=0x78e9c2")
filters.append("drawbox=x=151:y=555:w=1:h=34:color=0x355565:t=fill")
for idx,(a,b,text) in enumerate(captions,1):
    show=":enable='between(n,"+str(a)+","+str(b-1)+")'"
    filters.append("drawtext="+font+f":text='{idx:02}  /  {len(captions):02}':x=850:y=564:fontsize=17:fontcolor=0x9cbcca"+show)
    filters.append("drawbox=x=0:y=600:w="+str(round(960*idx/len(captions)))+":h=4:color=0x78e9c2:t=fill"+show)
    filters.append("drawtext="+font+":text='"+text+"':x=184:y=561:fontsize=22:fontcolor=0xeff8ff:enable='between(n,"+str(a)+","+str(b-1)+")'")
args=[imageio_ffmpeg.get_ffmpeg_exe(),"-hide_banner","-loglevel","error","-y","-f","image2pipe","-vcodec","png","-framerate",str(fps),"-i","-","-i",str(src/"track.wav"),"-vf",",".join(filters),"-c:v","libx264","-crf","17","-pix_fmt","yuv420p","-c:a","aac","-movflags","+faststart",str(dest/"Blick-0.8.0-demo.mp4")]
with subprocess.Popen(args,stdin=subprocess.PIPE) as proc:
    for image in frames:proc.stdin.write(image.read_bytes())
    proc.stdin.close()
    if proc.wait():raise RuntimeError("Video encoding failed")
print(len(frames), "frames,", len(frames)/fps, "seconds,", len(tracks), "sound events")
