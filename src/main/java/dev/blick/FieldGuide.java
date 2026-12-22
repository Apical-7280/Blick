package dev.blick;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import static dev.blick.TacticalUi.*;
import static org.lwjgl.glfw.GLFW.*;

/** A local reference and practice surface. No world targets, packets or changes to player preferences. */
final class FieldGuide extends Screen {
    private static final String[] TABS={"镜头","地图","信号","表情"};
    private record Row(String key,String action){}
    private final Screen parent;
    private final Theme theme;
    private final int level;
    private final MapGesture practice=new MapGesture(true);
    private int page,x,y,played=-1;
    private long playedAt;
    private Row[][] rows;
    private String signal;

    FieldGuide(Screen parent,int volume,Theme theme){
        super(Text.literal("操作手册"));
        this.parent=parent;this.level=volume;this.theme=theme;
    }
    private static String keyName(KeyBinding binding){
        return binding.isUnbound()?"未绑定":binding.getBoundKeyLocalizedText().getString();
    }
    @Override protected void init(){
        use(theme);
        x=(width-300)/2;y=(height-224)/2;
        signal=keyName(BlickClient.signal);
        String observe=keyName(BlickClient.observe),edit=keyName(BlickClient.interact);
        String emote=keyName(BlickClient.emote),reply=keyName(BlickClient.reply);
        rows=new Row[][]{
            {
                new Row(observe,"按住看队友，本体仍可挖掘和放置"),
                new Row(keyName(BlickClient.cycle),"选择下一人，观察中也能切换"),
                new Row(observe+" + "+edit,"窗外拖动环绕，窗内拖动小窗"),
                new Row(keyName(BlickClient.closer)+" / "+keyName(BlickClient.farther),"推近或拉远，编辑时也能用滚轮"),
                new Row(keyName(BlickClient.swap),"交换主画面与小窗，再按一次还原"),
                new Row(keyName(BlickClient.assist),"按住查看受伤队友，松手回到原视角")
            },{
                new Row(edit,"按住操作小地图，右键头像固定实况"),
                new Row("E / Q","小地图切换玩家或回到当前玩家"),
                new Row("F","小地图定位最近信号，再按可切换"),
                new Row(keyName(BlickClient.quickMap),"按住看战术地图，悬停队友预览实况"),
                new Row(keyName(BlickClient.map),"打开共享地图，按 F 拖绘路线"),
                new Row(signal,"指向共享方块或实况画面，按住划动")
            },{},{
                new Row(keyName(BlickClient.nextEmote),"打开表情面板，拖入 GIF 或 PNG"),
                new Row("F / 右键","收藏预览的表情，最多八个"),
                new Row("Enter","保存默认表情和收藏，Esc 放弃选择"),
                new Row(emote,"点按发常用表情，长按打开轮盘"),
                new Row("滚轮","轮盘翻页，松键发送，回到中心取消"),
                new Row(keyName(client.options.togglePerspectiveKey),"切换第三人称可看自己头顶的表情")
            }
        };
        replyTip=reply+" 回应收到    Shift + "+reply+" 正赶来";
    }
    private String replyTip;
    @Override public boolean shouldPause(){return false;}
    @Override public void removed(){practice.cancel();use(Feedback.theme);}
    @Override public void close(){client.setScreen(parent);}
    private int tab(double u,double v){
        if(v<5 || v>=25 || u<78 || u>=290)return -1;
        return (int)(u-78)/53;
    }
    private int cell(double u,double v){
        if(u<10 || u>=290 || v<51 || v>=174)return -1;
        int r=(int)(v-51)/41;
        return 4*r+(int)(u-10)/(r==2?56:70);
    }
    private void play(int type){
        played=type;playedAt=Util.getMeasuringTimeMs();
        Feedback.play(type,level);
    }
    private void train(){
        if(practice.active())return;
        page=2;
        var window=client.getWindow();
        int u=(int)(client.mouse.getX()*width/window.getWidth());
        int v=(int)(client.mouse.getY()*height/window.getHeight());
        practice.beginPicture(u,v,this::play);
    }
    private void turn(int delta){page=Math.floorMod(page+delta,TABS.length);}
    @Override public boolean keyPressed(int key,int scan,int mods){
        if(key==GLFW_KEY_ESCAPE){
            if(practice.active())practice.cancel();else close();
            return true;
        }
        if(BlickClient.signal.matchesKey(key,scan)){train();return true;}
        if(practice.active())return true;
        switch(key){
            case GLFW_KEY_LEFT -> turn(-1);
            case GLFW_KEY_RIGHT -> turn(1);
            case GLFW_KEY_TAB -> turn(hasShiftDown()?-1:1);
            case GLFW_KEY_SLASH,GLFW_KEY_ENTER -> close();
        }
        return true;
    }
    @Override public boolean keyReleased(int key,int scan,int mods){
        if(BlickClient.signal.matchesKey(key,scan)){practice.release(client);return true;}
        return super.keyReleased(key,scan,mods);
    }
    @Override public boolean mouseClicked(double mx,double my,int button){
        if(practice.active())return true;
        double u=mx-x,v=my-y;
        int tab=tab(u,v);
        if(button==0 && tab>=0)page=tab;
        else if(button==0 && u>=194 && u<291 && v>=197 && v<217)close();
        else if(BlickClient.signal.matchesMouse(button))train();
        else if(button==0 && page==2 && cell(u,v)>=0)play(cell(u,v));
        return true;
    }
    @Override public boolean mouseReleased(double mx,double my,int button){
        if(BlickClient.signal.matchesMouse(button)){practice.release(client);return true;}
        return super.mouseReleased(mx,my,button);
    }
    @Override public boolean mouseScrolled(double mx,double my,double amount){
        if(practice.active())practice.page();else turn(amount>0?-1:1);
        return true;
    }
    private void signals(DrawContext c,int mx,int my){
        int hovered=cell(mx-x,my-y);
        String note="按住 "+signal+" 划动练习，或点击试听";
        c.drawTextWithShadow(textRenderer,textRenderer.trimToWidth(note,196),x+12,y+35,WHITE);
        String state=level==0?"已静音":"仅自己可听";
        c.drawTextWithShadow(textRenderer,state,x+287-textRenderer.getWidth(state),y+35,GOLD);
        for(int i=0;i<Wire.NAMES.length;i++){
            int row=Math.min(2,i/4),w=row==2?56:70;
            int left=x+10+(i-row*4)*w,top=y+51+41*row,cx=left+w/2-1;
            int ink=0xff000000|Wire.COLORS[i];
            boolean hot=hovered==i,chosen=i==played;
            c.fill(left,top,left+w-2,top+39,chosen?mix(PANEL,ink,.22f):hot?LINE:SURFACE);
            if(chosen || hot)corners(c,left,top,w-2,39,5,ink);
            SignalIcon.draw(c,i,cx,top+13,ink);
            c.drawCenteredTextWithShadow(textRenderer,Wire.NAMES[i],cx,top+26,chosen?ink:WHITE);
            if(chosen && !Feedback.reducedMotion){
                float t=(Util.getMeasuringTimeMs()-playedAt)/850f;
                if(t<1)c.fill(left,top+38,left+Math.round((w-2)*(1-t)),top+39,ink);
            }
        }
        String hint=played<0?"长按时滚轮切页，回中取消":"已选 "+Wire.NAMES[played]+"    "+replyTip;
        c.drawTextWithShadow(textRenderer,textRenderer.trimToWidth(hint,278),x+12,y+181,MUTED);
    }
    @Override public void render(DrawContext c,int mx,int my,float delta){
        c.fill(0,0,width,height,0xaa050e16);
        c.fill(x,y,x+300,y+224,PANEL);
        corners(c,x,y,300,224,8,ACCENT);
        c.drawTextWithShadow(textRenderer,"操作手册",x+14,y+10,ACCENT);
        for(int i=0;i<4;i++){
            int l=x+78+53*i;
            boolean hot=tab(mx-x,my-y)==i;
            c.fill(l,y+5,l+51,y+25,page==i?SELECTED:hot?LINE:SURFACE);
            if(page==i)c.fill(l,y+24,l+51,y+25,ACCENT);
            c.drawCenteredTextWithShadow(textRenderer,TABS[i],l+25,y+11,page==i?ACCENT:WHITE);
        }
        c.fill(x+9,y+28,x+291,y+29,LINE);
        String tooltip=null;
        if(page==2)signals(c,mx,my);
        else {
            for(int i=0;i<rows[page].length;i++){
                var row=rows[page][i];
                int top=y+33+i*24;
                boolean hot=mx>=x+9 && mx<x+291 && my>=top && my<top+22;
                c.fill(x+9,top,x+291,top+22,hot?SELECTED:SURFACE);
                String key=textRenderer.trimToWidth(row.key,69);
                key(c,key,x+51-Math.max(13,textRenderer.getWidth(key)+8)/2,top+4);
                String action=textRenderer.trimToWidth(row.action,190);
                c.drawTextWithShadow(textRenderer,action,x+95,top+7,hot?ACCENT:WHITE);
                if(hot && (!key.equals(row.key) || !action.equals(row.action)))tooltip=row.key+"  "+row.action;
            }
            String note=switch(page){
                case 0 -> Party.size()+" 名队友    远程观察时白十字用于挖掘，金色用于报点";
                case 1 -> "地图空白区暂时没有共享视野。右键小地图回到本体。";
                default -> "当前表情  "+Emotes.caption(Emotes.selected());
            };
            c.drawTextWithShadow(textRenderer,textRenderer.trimToWidth(note,276),x+12,y+181,MUTED);
        }
        boolean back=mx>=x+194 && mx<x+291 && my>=y+197 && my<y+217;
        c.drawTextWithShadow(textRenderer,"左右键或滚轮翻页",x+13,y+203,MUTED);
        c.fill(x+194,y+197,x+291,y+217,back?WHITE:ACCENT);
        String label="返回设置  Esc";
        c.drawText(textRenderer,label,x+242-textRenderer.getWidth(label)/2,y+203,PANEL,false);
        if(tooltip!=null)c.drawTooltip(textRenderer,Text.literal(tooltip),mx,my);
        practice.render(c,width,height,mx,my);
    }
}
