package dev.blick;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import static dev.blick.TacticalUi.*;

/** Staged camera preferences. A switch to other tabs must not apply or discard the edits. */
final class CameraSettings {
    private static final int[] FPS={20,30,45,60,90,120},ORBIT={0,10,20,30,45,60,90,120},BUDGET={0,4,8,12};
    private static final String[][] OPTIONS={
        {"20","30","45","60","90","120"},{"关","10","20","30","45","60","90","120"},{"自动","4 M","8 M","12 M"},
        {"柔和","标准","灵敏"},{"隐藏","显示"},{"关闭","提示","切回本体"}
    };
    private static final String[] TITLES={"实况帧率","允许队友环绕","视频带宽","镜头响应","实况性能","本体受伤时"};
    private static int index(int[] choices,int value){
        for(int i=0;i<choices.length;i++)if(choices[i]==value)return i;
        return 0;
    }
    private final int[] choice={index(FPS,Feedback.streamRate),index(ORBIT,Feedback.orbitRate),
            index(BUDGET,Feedback.bandwidth),Feedback.speed,Feedback.stats?1:0,Feedback.bodyMode};
    private static final int ROW=24,LEFT=92,WIDTH=192;
    boolean active;
    private int row;
    void commit(){
        Feedback.streamRate=FPS[choice[0]];
        Feedback.orbitRate=ORBIT[choice[1]];
        Feedback.bandwidth=BUDGET[choice[2]];
        Feedback.speed=choice[3];
        Feedback.stats=choice[4]!=0;
        Feedback.bodyMode=choice[5];
    }
    void move(int delta){row=Math.floorMod(row+delta,choice.length);}
    void change(int delta){choice[row]=Math.floorMod(choice[row]+delta,OPTIONS[row].length);}
    String hint(){
        int rate=StreamBudget.configured(FPS[choice[0]],BUDGET[choice[2]]);
        return switch(row){
            case 0 -> rate<FPS[choice[0]]?"4 M 档最高 60 帧。要开启高刷，请先调高视频带宽。":
                    rate>60?"高刷需双方都开启，建议预留充足带宽和显卡余量。":
                    "观看和分享的帧率上限。卡顿时可降到 45 或 30 帧。";
            case 1 -> choice[1]==0?"只分享普通实况，不允许队友环绕。":
                    "队友环绕时每秒额外渲染最多 "+Math.min(rate,ORBIT[choice[1]])+" 帧，共享实况帧率上限。";
            case 2 -> choice[2]==0?"按网络情况调整画质，优先保持连贯。":
                    BUDGET[choice[2]]==4?"目标约 4 Mb/s，最高 60 帧。适合上行带宽有限时。":
                    "目标约 "+BUDGET[choice[2]]+" Mb/s。降低带宽会减少画面细节。";
            case 3 -> "影响本机镜头的跟随速度。精简动效会跳过过渡。";
            case 4 -> "显示实际帧率、平均耗时、接收带宽和画面分辨率。";
            default -> switch(choice[5]){
                case 0 -> "关闭本体小窗受伤提示，保留挖掘进度。";
                case 1 -> "本体受伤时小窗显示剩余生命，镜头保持不变。";
                default -> "本体受伤时将队友移入小窗，编辑时只提示。";
            };
        };
    }
    private static int pick(double x,double y,int i){
        if(y<34+i*ROW || y>=52+i*ROW || x<LEFT || x>=LEFT+WIDTH)return -1;
        return (int)(x-LEFT)/(WIDTH/OPTIONS[i].length);
    }
    void click(double mx,double my){
        if(mx<9 || mx>=291 || my<32 || my>=176)return;
        row=(int)(my-32)/ROW;
        int index=pick(mx,my,row);
        if(index>=0)choice[row]=index;
        else if(mx<LEFT)change(1);
    }
    void render(DrawContext c,int x,int y,int mx,int my){
        var font=MinecraftClient.getInstance().textRenderer;
        for(int i=0;i<choice.length;i++){
            int top=y+32+ROW*i;
            c.fill(x+9,top,x+291,top+22,row==i?SELECTED:SURFACE);
            if(row==i)c.fill(x+9,top,x+11,top+22,ACCENT);
            c.drawTextWithShadow(font,TITLES[i],x+18,top+7,WHITE);
            int w=WIDTH/OPTIONS[i].length,over=pick(mx-x,my-y,i);
            for(int j=0;j<OPTIONS[i].length;j++){
                int u=x+LEFT+j*w;
                boolean on=choice[i]==j;
                int color=i<2 && j>=OPTIONS[i].length-2?GOLD:ACCENT;
                c.fill(u,top+2,u+w-2,top+20,on?mix(PANEL,color,.22f):over==j?LINE:PANEL);
                if(on)corners(c,u,top+2,w-2,18,4,color);
                c.drawCenteredTextWithShadow(font,OPTIONS[i][j],u+w/2-1,top+7,on?color:WHITE);
            }
        }
    }
}
