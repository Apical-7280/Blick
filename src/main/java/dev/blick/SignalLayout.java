package dev.blick;

import java.util.*;
import dev.blick.BlickClient.HudBox;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

/** Project using the same axes as mouse picking. The rear half of the compass
 * folds towards the bottom of the screen instead of mirroring left and right. */
final class SignalLayout {
    static final int HEIGHT=18;
    record Aim(int x,int y,boolean edge,float angle){}
    private final int width,height;
    private final Vec3d offset,xAxis,yAxis,zAxis;
    private final double focal;
    private final List<HudBox> slots,edgeSlots;
    private final double imageHalfWidth,imageHalfHeight;

    SignalLayout(int w,int h,FrameAxes axes,PicturePointer video,List<HudBox> obstacles){
        width=w;height=h;
        imageHalfWidth=video==null?w*.5:video.w()*.5;
        imageHalfHeight=video==null?h*.5:video.h()*.5;
        double halfX=video==null?w*.5:video.w()*.5*Wire.WIDTH/video.sw();
        double halfY=video==null?h*.5:video.h()*.5*Wire.HEIGHT/video.sh();
        offset=axes.offset();
        Vec3d n=axes.right().crossProduct(axes.up());
        double inv=1/n.dotProduct(axes.center());
        xAxis=axes.up().crossProduct(axes.center()).multiply(inv*halfX);
        yAxis=axes.center().crossProduct(axes.right()).multiply(-inv*halfY);
        zAxis=n.multiply(inv);
        focal=halfY/axes.up().length();
        slots=new ArrayList<>(obstacles);
        slots.sort(Comparator.comparingInt(HudBox::left));
        edgeSlots=new ArrayList<>(slots);
        // Even with a large inset, prefer an abbreviated edge cue to a card over the player's hands.
        insert(edgeSlots,new HudBox(w/4,h/4,w-w/4,h-h/4));
    }

    Aim project(Vec3d relative){
        Vec3d d=relative.subtract(offset);
        double x=d.dotProduct(xAxis),y=d.dotProduct(yAxis),z=d.dotProduct(zAxis);
        double limitX=width*.5-12,limitY=height*.5-12;
        boolean edge=z<=.01 || Math.abs(x)>(imageHalfWidth-12)*z || Math.abs(y)>(imageHalfHeight-12)*z;
        if(z<0)y+=-z*focal;
        if(edge && Math.abs(x)+Math.abs(y)<.001)y=1;
        double scale=edge?Math.max(Math.abs(x)/limitX,Math.abs(y)/limitY):z;
        return new Aim((int)Math.round(width*.5+x/scale),(int)Math.round(height*.5+y/scale),
                edge,(float)Math.atan2(y,x));
    }

    // The closest free rectangle either touches an obstruction or sits at the aim.
    // Scan only these rows, merging horizontal intervals in increasing x order.
    HudBox nearest(Aim aim,int w){
        if(!aim.edge)return scan(aim,w,slots);
        HudBox edge=scan(aim,w,edgeSlots);
        return edge==null && w<=32?scan(aim,w,slots):edge;
    }
    private HudBox scan(Aim aim,int w,List<HudBox> slots){
        int maxX=width-4-w,maxY=height-4-HEIGHT;
        if(maxX<4 || maxY<4)return null;
        int tx=MathHelper.clamp(aim.x-w/2,4,maxX),ty=MathHelper.clamp(aim.y-HEIGHT/2,4,maxY);
        int best=Integer.MAX_VALUE;
        HudBox chosen=null;
        for(int i=-1;i<slots.size()*2;i++){
            int y=ty;
            if(i>=0){
                HudBox b=slots.get(i/2);
                y=i%2==0?b.top()-HEIGHT-2:b.bottom()+2;
            }
            int dy=y-ty;
            if(y<4 || y>maxY || dy*dy>=best)continue;
            int left=4;
            for(int j=0;j<=slots.size() && left<=maxX;j++){
                HudBox b=j==slots.size()?null:slots.get(j);
                if(b!=null && (b.top()>=y+HEIGHT+2 || b.bottom()<=y-2))continue;
                int right=b==null?maxX:Math.min(maxX,b.left()-w-2);
                if(left<=right){
                    int x=MathHelper.clamp(tx,left,right);
                    int cost=(x-tx)*(x-tx)+dy*dy;
                    if(cost<best){
                        chosen=new HudBox(x,y,x+w,y+HEIGHT);
                        best=cost;
                        if(best==0)return chosen;
                    }
                }
                if(b!=null)left=Math.max(left,b.right()+2);
            }
        }
        return chosen;
    }

    void reserve(HudBox b){
        insert(slots,b);
        insert(edgeSlots,b);
    }
    private static void insert(List<HudBox> slots,HudBox b){
        int i=0;
        while(i<slots.size() && slots.get(i).left()<b.left())i++;
        slots.add(i,b);
    }
    boolean clear(int x,int y,int radius){
        for(var b:slots)if(b.overlaps(x-radius,y-radius,x+radius,y+radius))return false;
        return true;
    }
}
