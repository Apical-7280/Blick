package dev.blick;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;
import static dev.blick.TacticalUi.*;

final class OrbitEditor extends Screen {
    private final boolean priorOrbit=Lens.orbit;
    private final float priorYaw=Lens.yaw,priorPitch=Lens.pitch;
    private final double priorX=LiveView.panX,priorZ=LiveView.panZ;
    private final float priorZoom=Lens.nearGoal();
    OrbitEditor(){super(Text.literal("环绕观察"));}
    @Override public boolean shouldPause(){return false;}
    @Override public void render(DrawContext c,int mx,int my,float delta){
        int cx=width/2,cy=height/2;
        corners(c,cx-17,cy-17,35,35,6,ACCENT);
        String label=(Lens.orbit?"环绕":"跟随")+"   ·   "+Lens.value(false);
        int half=textRenderer.getWidth(label)/2+8;
        c.fill(cx-half,height-59,cx+half,height-42,PANEL);
        c.drawCenteredTextWithShadow(textRenderer,label,cx,height-55,ACCENT);
        String tip="拖动环绕   滚轮推拉   右键复位   松键保留   Esc 取消";
        half=textRenderer.getWidth(tip)/2+9;
        c.fill(cx-half,height-41,cx+half,height-24,PANEL);
        c.drawCenteredTextWithShadow(textRenderer,tip,cx,height-37,WHITE);
    }
    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy){
        if(button==0)Lens.rotate(client,dx,dy);
        return true;
    }
    @Override public boolean mouseClicked(double x,double y,int button){
        if(Party.click(client,x,y,button))return true;
        if(button==1)Lens.restore();
        return true;
    }
    @Override public boolean mouseScrolled(double x,double y,double amount){
        if(!Party.scroll(client,x,y,amount))Lens.adjust(false,amount);
        return true;
    }
    @Override public boolean keyPressed(int key,int scan,int mods){
        if(key==GLFW.GLFW_KEY_ESCAPE){
            Lens.orbit=priorOrbit;Lens.yaw=priorYaw;Lens.pitch=priorPitch;
            LiveView.panX=priorX;LiveView.panZ=priorZ;Lens.restoreNear(priorZoom);
            close();return true;
        }
        return super.keyPressed(key,scan,mods);
    }
    @Override public boolean keyReleased(int key,int scan,int mods){
        if(BlickClient.endObservation(client,key,scan,-1) || BlickClient.interact.matchesKey(key,scan)){close();return true;}
        return super.keyReleased(key,scan,mods);
    }
    @Override public boolean mouseReleased(double x,double y,int button){
        if(BlickClient.endObservation(client,-1,0,button) || BlickClient.interact.matchesMouse(button))close();
        return true;
    }
    @Override public void removed(){BlickClient.resumeObservation(client);}
}
