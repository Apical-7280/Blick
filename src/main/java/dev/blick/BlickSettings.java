package dev.blick;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;
import static dev.blick.TacticalUi.*;
import static org.lwjgl.glfw.GLFW.*;

final class BlickSettings extends Screen {
    private static final String[] LABELS={"共享范围","常驻队友栏","受伤提醒","遇险定位","界面动效","信号音量"};
    private static final String[] MODES={"未分队互通","仅限同队","关闭共享"};
    private static final String[] SCOPE_HINT={
        "未分队时与所有未分队玩家共享，入队后仅限同队。",
        "仅与原版同队玩家共享，未分队时仅自己可见。",
        "停止互相观察、共享视野、状态、信号和表情。"
    };
    private int scope=Feedback.sharing,level=Feedback.volume;
    private boolean show=Feedback.roster,warn=Feedback.alerts,focus=Feedback.locate,reduced=Feedback.reducedMotion;
    private int x,y,row;
    private boolean dragging,appearance,beams=Feedback.beams;
    private Theme theme=Feedback.theme;
    private int styleRow;
    private static final Theme[] STYLES=Theme.values();
    private final CameraSettings camera=new CameraSettings();

    BlickSettings(){super(Text.literal("协作设置"));}
    @Override protected void init(){use(theme);x=(width-300)/2;y=(height-224)/2;}
    @Override public void removed(){use(Feedback.theme);}
    private void guide(){dragging=false;client.setScreen(new FieldGuide(this,level,theme));}
    @Override public boolean shouldPause(){return false;}
    private void apply(){
        camera.commit();
        Feedback.apply(client,scope,show,warn,focus,reduced,level,theme,beams);
        close();
    }
    private String hint(){
        if(camera.active)return camera.hint();
        if(appearance)return switch(styleRow){
            case 0 -> "选择主题可即时预览，Esc 放弃本次更改。";
            case 1 -> "在方块落点显示立体光柱，关闭后仍有方向提示。";
            default -> "精简模式保留静态标记，减少闪动和位移。";
        };
        return switch(row){
            case 0 -> SCOPE_HINT[scope];
            case 1 -> "显示最多四名队友的生命和距离，危急队友优先。";
            case 2 -> "队友受伤时提示血量，按住 "+BlickClient.assist.getBoundKeyLocalizedText().getString()+" 临时观察。";
            case 3 -> warn?"危急提醒期间打开战术地图或小地图，自动定位队友。":"请先开启受伤提醒。";
            case 4 -> "精简模式可减少信号扩散、提示滑动和镜头过渡。";
            default -> "拖动滑块试听，调至零可静音。";
        };
    }
    private void change(int step){
        if(camera.active){camera.change(step);return;}
        if(appearance){
            if(styleRow==0){theme=STYLES[Math.floorMod(theme.ordinal()+step,STYLES.length)];use(theme);}
            else if(styleRow==1)beams=!beams;
            else reduced=!reduced;
            return;
        }
        switch(row){
            case 0 -> scope=Math.floorMod(scope+step,3);
            case 1 -> show=!show;
            case 2 -> warn=!warn;
            case 3 -> {if(warn)focus=!focus;}
            case 4 -> reduced=!reduced;
            case 5 -> {level=MathHelper.clamp(level+step*5,0,100);Feedback.play(8,level);}
        }
    }
    private int hovered(double mx,double my){
        if(appearance || camera.active)return -1;
        if(mx<x+9 || mx>=x+291 || my<y+32 || my>=y+176)return -1;
        return (int)(my-y-32)/24;
    }
    @Override public void mouseMoved(double mx,double my){
        int h=hovered(mx,my);
        if(h>=0 && !dragging)row=h;
    }
    private void slide(double mx){level=MathHelper.clamp((int)Math.round(mx-x-146),0,100);}
    @Override public boolean mouseClicked(double mx,double my,int button){
        if(button!=0)return false;
        if(my>=y+4 && my<y+24){
            if(mx>=x+50 && mx<x+144){appearance=mx>=x+98;camera.active=false;dragging=false;}
            else if(mx>=x+146 && mx<x+194)client.setScreen(new HudLayout(this));
            else if(mx>=x+194 && mx<x+240){camera.active=true;appearance=dragging=false;}
            else if(mx>=x+242 && mx<x+291)guide();
            return true;
        }
        if(camera.active && my>=y+32 && my<y+176){camera.click(mx-x,my-y);return true;}
        if(appearance && mx>=x+9 && mx<x+291 && my>=y+32 && my<y+176){
            if(my<y+118){
                styleRow=0;theme=STYLES[(int)(mx-x-9)/94];use(theme);
            }else {styleRow=my<y+147?1:2;change(1);}
            return true;
        }
        int h=hovered(mx,my);
        if(h>=0){
            row=h;
            if(row==5){dragging=true;slide(mx);}
            else change(row==0 && mx>=x+164 && mx<x+210?-1:1);
            return true;
        }
        if(my>=y+197 && my<y+217){
            if(mx>=x+154 && mx<x+291)apply();
            else if(mx>=x+9 && mx<x+146)close();
            return true;
        }
        return false;
    }
    @Override public boolean mouseDragged(double mx,double my,int button,double dx,double dy){
        if(!dragging || button!=0)return false;
        slide(mx);return true;
    }
    @Override public boolean mouseReleased(double mx,double my,int button){
        if(button!=0 || !dragging)return false;
        dragging=false;Feedback.play(8,level);return true;
    }
    @Override public boolean keyPressed(int key,int scan,int mods){
        switch(key){
            case GLFW_KEY_SLASH -> guide();
            case GLFW_KEY_T -> {appearance=!appearance;camera.active=dragging=false;}
            case GLFW_KEY_C -> {camera.active=!camera.active;appearance=dragging=false;}
            case GLFW_KEY_L -> client.setScreen(new HudLayout(this));
            case GLFW_KEY_DOWN,GLFW_KEY_TAB -> move(hasShiftDown()?-1:1);
            case GLFW_KEY_UP -> move(-1);
            case GLFW_KEY_LEFT -> change(-1);
            case GLFW_KEY_RIGHT,GLFW_KEY_SPACE -> change(1);
            case GLFW_KEY_ENTER,GLFW_KEY_KP_ENTER -> apply();
            default -> {return super.keyPressed(key,scan,mods);}
        }
        return true;
    }
    private void move(int step){
        if(camera.active)camera.move(step);
        else if(appearance)styleRow=Math.floorMod(styleRow+step,3);
        else row=Math.floorMod(row+step,6);
    }
    private void styleCards(DrawContext c,int mx,int my){
        for(int i=0;i<3;i++){
            Theme t=STYLES[i];
            int l=x+10+94*i,top=y+32;
            boolean hot=mx>=l && mx<l+91 && my>=top && my<top+84;
            c.fill(l,top,l+91,top+84,t.surface);
            c.fillGradient(l+2,top+2,l+89,top+59,t.panel,t.line);
            // A miniature skyline with a matching horizon and a signal above the ridge.
            for(int k=0;k<17;k++){
                int u=l+3+k*5;
                int ridge=top+39+(int)Math.round(5*Math.sin(k*.82)+4*Math.sin(k*.43));
                c.fill(u,ridge,u+5,top+59,t.panel);
                c.fill(u,ridge,u+5,ridge+1,mix(t.surface,t.accent,.32f));
                if(k%3==1)c.fill(u+2,top+6+(k*17)%19,u+3,top+7+(k*17)%19,t.muted);
            }
            int px=l+46,py=top+19;
            c.fillGradient(px-4,py+5,px+4,top+40,alpha(t.accent,10),alpha(t.accent,128));
            c.fill(px,py+4,px+1,top+41,t.accent);
            glyph(c,8,px,py,1,t.accent);
            c.fill(px-6,top+40,px+7,top+41,t.accent);
            c.drawCenteredTextWithShadow(textRenderer,t.name,l+45,top+67,t==theme?t.accent:WHITE);
            if(t==theme){
                c.drawBorder(l,top,91,84,t.accent);
                c.fill(l+6,top+69,l+10,top+73,t.accent);
            }else if(hot)corners(c,l,top,91,84,7,t.muted);
        }
        for(int i=1;i<=2;i++){
            int top=y+121+27*(i-1);
            boolean hot=mx>=x+9 && mx<x+291 && my>=top && my<top+25;
            c.fill(x+9,top,x+291,top+24,hot || styleRow==i?SELECTED:SURFACE);
            c.drawTextWithShadow(textRenderer,i==1?"世界信号光柱":"界面动效",x+18,top+8,WHITE);
            boolean on=i==1?beams:!reduced;
            String state=i==1?(on?"开启":"关闭"):(on?"完整":"精简");
            c.drawTextWithShadow(textRenderer,state,x+226,top+8,on?ACCENT:MUTED);
            c.fill(x+258,top+7,x+281,top+17,on?ACCENT:LINE);
            int p=on?x+272:x+260;
            c.fill(p,top+9,p+7,top+15,on?PANEL:MUTED);
        }
    }
    @Override public void render(DrawContext c,int mx,int my,float delta){
        c.fill(0,0,width,height,0xaa050e16);
        c.fill(x,y,x+300,y+224,PANEL);
        corners(c,x,y,300,224,8,ACCENT);
        c.drawTextWithShadow(textRenderer,"BLICK",x+13,y+11,ACCENT);
        for(int i=0;i<4;i++){
            int l=x+50+48*i;
            boolean active=i==(camera.active?3:appearance?1:0);
            boolean hot=mx>=l && mx<l+46 && my>=y+4 && my<y+24;
            c.fill(l,y+4,l+45,y+23,active?SELECTED:hot?LINE:SURFACE);
            if(active)c.fill(l,y+22,l+45,y+23,ACCENT);
            c.drawCenteredTextWithShadow(textRenderer,i==0?"协作":i==1?"外观 T":i==2?"布局 L":"镜头 C",l+22,y+9,active?ACCENT:WHITE);
        }
        boolean help=mx>=x+242 && mx<x+291 && my>=y+4 && my<y+24;
        c.fill(x+242,y+4,x+291,y+23,help?LINE:SURFACE);
        c.drawCenteredTextWithShadow(textRenderer,"操作 ?",x+266,y+9,help?WHITE:GOLD);
        c.fill(x+9,y+27,x+291,y+28,LINE);
        if(camera.active)camera.render(c,x,y,mx,my);
        else if(appearance)styleCards(c,mx,my);
        else for(int i=0;i<6;i++){
            int top=y+32+i*24;
            boolean selected=row==i,disabled=i==3 && !warn;
            c.fill(x+9,top,x+291,top+22,selected?SELECTED:SURFACE);
            if(selected)c.fill(x+9,top,x+11,top+22,ACCENT);
            c.drawTextWithShadow(textRenderer,LABELS[i],x+18,top+7,disabled?MUTED:WHITE);
            if(i==0){
                c.drawCenteredTextWithShadow(textRenderer,MODES[scope],x+228,top+7,scope==0?GOLD:ACCENT);
                c.drawTextWithShadow(textRenderer,"<",x+176,top+7,MUTED);
                c.drawTextWithShadow(textRenderer,">",x+276,top+7,MUTED);
            }else if(i==5){
                int p=x+146;
                c.fill(p,top+10,p+100,top+13,LINE);
                c.fill(p,top+10,p+level,top+13,ACCENT);
                c.fill(p+level-2,top+6,p+level+2,top+17,WHITE);
                c.drawCenteredTextWithShadow(textRenderer,level+"%",x+268,top+7,WHITE);
            }else{
                boolean on=i==1?show:i==2?warn:i==3?warn && focus:!reduced;
                String value=i==4?(on?"完整":"精简"):(on?"开启":"关闭");
                c.drawTextWithShadow(textRenderer,value,x+226,top+7,on?ACCENT:MUTED);
                c.fill(x+258,top+6,x+281,top+16,on?ACCENT:LINE);
                int p=on?x+272:x+260;
                c.fill(p,top+8,p+7,top+14,on?PANEL:MUTED);
            }
        }
        c.drawTextWithShadow(textRenderer,textRenderer.trimToWidth(hint(),282),x+11,y+181,!camera.active && !appearance && row==0 && scope==0?GOLD:MUTED);
        boolean bottom=my>=y+197 && my<y+217;
        c.fill(x+9,y+197,x+146,y+217,bottom && mx>=x+9 && mx<x+146?LINE:SURFACE);
        c.fill(x+154,y+197,x+291,y+217,bottom && mx>=x+154 && mx<x+291?WHITE:ACCENT);
        c.drawCenteredTextWithShadow(textRenderer,"取消  Esc",x+77,y+203,WHITE);
        String save="保存  Enter";
        c.drawText(textRenderer,save,x+222-textRenderer.getWidth(save)/2,y+203,PANEL,false);
    }
}
