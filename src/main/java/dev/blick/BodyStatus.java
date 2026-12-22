package dev.blick;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.Util;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.MathHelper;
import static dev.blick.TacticalUi.*;

/** Only read local state. The inset must never aim, attack, or interrupt an input gesture. */
final class BodyStatus {
    private static final int HURT=0xffff796b;
    private static ClientPlayerEntity player;
    private static float previous;
    private static long until;
    private BodyStatus(){}

    static void reset(){player=null;previous=0;until=0;}
    static void tick(MinecraftClient mc){
        var self=mc.player;
        if(self==null || !self.isAlive() || self.isSpectator()){reset();return;}
        float health=self.getHealth();
        boolean lost=self==player && health<Math.min(previous,self.getMaxHealth());
        player=self;previous=health;
        if(Feedback.bodyMode==0 || !LiveView.remote(mc) || Lens.swapped){
            until=0;return;
        }
        if(!lost)return;
        until=Util.getMeasuringTimeMs()+2400;
        // Only switch on a new hit while the player is controlling their body.
        if(Feedback.bodyMode==2 && mc.currentScreen==null && LocalView.active()){
            Lens.swap(mc);
            BlickClient.hint(mc,"本体受伤  ·  已切回本体");
        }
    }
    private static boolean low(MinecraftClient mc){
        return mc.player.getHealth()<=mc.player.getMaxHealth()*.3f;
    }
    static boolean warning(MinecraftClient mc,long now){
        return Feedback.bodyMode!=0 && !Lens.swapped && mc.player.isAlive() && !mc.player.isSpectator()
                && (now<until || low(mc));
    }
    static int border(MinecraftClient mc,long now){
        if(!warning(mc,now))return ACCENT;
        if(Feedback.reducedMotion || low(mc))return HURT;
        return mix(ACCENT,HURT,MathHelper.clamp((until-now)/350f,0,1));
    }
    static int stage(MinecraftClient mc){
        return mc.interactionManager.isBreakingBlock()
                ?MathHelper.clamp(mc.interactionManager.getBlockBreakingProgress(),0,9):-1;
    }
    static void draw(DrawContext c,MinecraftClient mc,int x,int y,int w,int h,long now){
        var font=mc.textRenderer;
        int top=y+h+1, color=border(mc,now);
        c.fill(x-2,top,x+w+2,top+16,PANEL);
        corners(c,x-2,y-2,w+4,h+4,8,color);
        c.drawTextWithShadow(font,"本体",x+4,top+4,color);
        int stage=stage(mc);
        String target="未瞄准方块";
        if(mc.crosshairTarget instanceof BlockHitResult hit && hit.getType()==HitResult.Type.BLOCK){
            target=mc.world.getBlockState(hit.getBlockPos()).getBlock().getName().getString();
            if(stage>=0 && w>=108)target="挖掘 · "+target;
        }
        target=font.trimToWidth(target,w-34);
        c.drawTextWithShadow(font,target,x+w-4-font.getWidth(target),top+4,WHITE);
        if(stage>=0){
            // The vanilla crack texture has ten stages. Never pretend to know the remaining time.
            int left=x+3,span=w-6;
            for(int i=0;i<10;i++){
                int ink=i<stage?GOLD:i==stage?mix(GOLD,LINE,.5f):LINE;
                c.fill(left+span*i/10,top+13,left+span*(i+1)/10-1,top+15,ink);
            }
        }
        if(!warning(mc,now))return;
        int available=w-(mc.currentScreen instanceof InsetEditor?40:6);
        String hp=(int)Math.ceil(mc.player.getHealth())+"/"+(int)Math.ceil(mc.player.getMaxHealth());
        String label=(low(mc)?"危急 ":"受伤 ")+hp;
        if(font.getWidth(label)+19>available)label=hp;
        label=font.trimToWidth(label,Math.max(0,available-19));
        int right=x+w-3,left=right-font.getWidth(label)-19;
        c.fill(left,y+3,right,y+18,alpha(PANEL,240));
        c.fill(left,y+3,left+2,y+18,HURT);
        c.fill(left+5,y+9,left+13,y+11,HURT);
        c.fill(left+8,y+6,left+10,y+14,HURT);
        c.drawTextWithShadow(font,label,left+15,y+6,WHITE);
    }
}
