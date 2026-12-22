package dev.blick;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import static dev.blick.TacticalUi.*;

/** Staged camera preferences. A switch to other tabs must not apply or discard the edits. */
final class CameraSettings {
    private static final String[][] OPTIONS={
        {"关闭","10 帧","20 帧"},{"柔和","标准","灵敏"},{"隐藏","显示"},{"关闭","提示","切回本体"}
    };
    private static final String[] TITLES={"允许队友环绕","镜头响应","实况性能","本体受伤时"};
    private static final String[] DETAILS={"额外渲染上限","推拉与转场","帧率与往返耗时","远程观察期间"};
    private final int[] choice={Feedback.orbitRate/10,Feedback.speed,Feedback.stats?1:0,Feedback.bodyMode};
    private static final int ROW=36;
    boolean active;
    private int row;
    void commit(){
        Feedback.orbitRate=choice[0]*10;
        Feedback.speed=choice[1];
        Feedback.stats=choice[2]!=0;
        Feedback.bodyMode=choice[3];
    }
    void move(int delta){row=Math.floorMod(row+delta,choice.length);}
    void change(int delta){choice[row]=Math.floorMod(choice[row]+delta,OPTIONS[row].length);}
    String hint(){
        return switch(row){
            case 0 -> switch(choice[0]){
                case 0 -> "队友仍能看普通实况，当前共享范围继续生效。";
                case 1 -> "10 帧每秒，适合大多数场景。只在被环绕时渲染。";
                default -> "20 帧每秒，动作更连贯，显卡和网络开销更高。";
            };
            case 1 -> "影响本机镜头的跟随速度。精简动效会跳过过渡。";
            case 2 -> "查看每秒实际收到的帧数和请求到显示的平均毫秒数。";
            default -> switch(choice[3]){
                case 0 -> "关闭本体小窗受伤提示，保留挖掘进度。";
                case 1 -> "本体受伤时小窗显示剩余生命，镜头保持不变。";
                default -> "本体受伤时将队友移入小窗，编辑时只提示。";
            };
        };
    }
    private static int pick(double x,double y,int i){
        int left=110,w=168/OPTIONS[i].length;
        if(y<36+i*ROW || y>=61+i*ROW || x<left || x>=left+168)return -1;
        return (int)(x-left)/w;
    }
    void click(double mx,double my){
        if(mx<9 || mx>=291 || my<32 || my>=176)return;
        row=(int)(my-32)/ROW;
        int index=pick(mx,my,row);
        if(index>=0)choice[row]=index;
        else change(1);
    }
    void render(DrawContext c,int x,int y,int mx,int my){
        var font=MinecraftClient.getInstance().textRenderer;
        for(int i=0;i<choice.length;i++){
            int top=y+32+ROW*i;
            c.fill(x+9,top,x+291,top+33,row==i?SELECTED:SURFACE);
            if(row==i)c.fill(x+9,top,x+11,top+33,ACCENT);
            c.drawTextWithShadow(font,TITLES[i],x+18,top+5,WHITE);
            c.drawTextWithShadow(font,DETAILS[i],x+18,top+18,MUTED);
            int w=168/OPTIONS[i].length;
            int over=pick(mx-x,my-y,i);
            for(int j=0;j<OPTIONS[i].length;j++){
                int u=x+110+j*w;
                boolean on=choice[i]==j;
                int color=i==0 && j==2?GOLD:ACCENT;
                c.fill(u,top+4,u+w-2,top+29,on?mix(PANEL,color,.22f):over==j?LINE:PANEL);
                if(on){
                    corners(c,u,top+4,w-2,25,4,color);
                    c.fill(u+w/2-6,top+25,u+w/2+4,top+26,color);
                }
                c.drawCenteredTextWithShadow(font,OPTIONS[i][j],u+w/2-1,top+12,on?color:WHITE);
            }
        }
    }
}
