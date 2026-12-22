package dev.blick;

import net.minecraft.client.gui.DrawContext;
import static dev.blick.TacticalUi.*;

/** Hand-drawn two-tone symbols for the enlarged radial menu. */
final class SignalIcon {
    private static void stroke(DrawContext c,int color,int... points){
        for(int i=2;i<points.length;i+=2)
            Atlas.line(c,points[i-2],points[i-1],points[i],points[i+1],2,color);
    }
    private static void diamond(DrawContext c,int x,int y,int radius,int color){
        for(int i=-radius;i<=radius;i++){
            int w=radius-Math.abs(i);
            c.fill(x-w,y+i,x+w+1,y+i+1,color);
        }
    }
    static void draw(DrawContext c,int id,int x,int y,int ink){
        var mat=c.getMatrices();
        mat.push();mat.translate(x,y,0);
        int light=mix(ink,WHITE,.85f);
        switch(id){
            case 0 -> {
                stroke(c,light,-7,-7,0,-2,7,-7);
                stroke(c,ink,-7,-1,0,5,7,-1);
                diamond(c,0,8,1,ink);
            }
            case 1 -> {
                stroke(c,ink,-7,6,0,0,7,6);
                stroke(c,light,-7,-1,0,-7,7,-1);
                c.fill(-1,1,2,8,ink);
            }
            case 2 -> {
                stroke(c,ink,-8,0,7,-7,1,8,-1,2,-8,0);
                stroke(c,light,-1,2,6,-6);
                stroke(c,ink,-8,7,-5,4);
            }
            case 3 -> {
                for(int d:new int[]{-1,1}){
                    stroke(c,ink,-6*d,7,7*d,-6);
                    stroke(c,ink,-7*d,2,-2*d,7);
                    stroke(c,light,3*d,-7,7*d,-7,7*d,-3);
                }
                diamond(c,0,0,2,light);
            }
            case 4 -> {
                stroke(c,ink,-7,-6,0,-7,7,-6,6,3,0,8,-6,3,-7,-6);
                c.fill(-1,-4,2,4,light);c.fill(-4,-1,5,1,light);
            }
            case 5,7,12 -> {
                stroke(c,ink,-8,0,-4,-4,0,-5,4,-4,8,0,4,4,0,5,-4,4,-8,0);
                if(id==7)stroke(c,light,-7,7,7,-7);
                else if(id==12)stroke(c,light,-4,0,-1,3,4,-3);
                else {diamond(c,0,0,2,light);c.fill(-1,-9,2,-7,ink);}
            }
            case 6 -> {
                stroke(c,ink,-6,-3,-5,-6,0,-8,5,-6,5,-2,0,1,0,3);
                diamond(c,0,7,2,light);
                stroke(c,light,-8,3,-5,3);
            }
            case 8 -> {
                stroke(c,ink,-6,-2,-4,-6,0,-7,4,-6,6,-2,5,2,0,8,-5,2,-6,-2);
                diamond(c,0,-2,2,light);
            }
            case 9 -> {
                stroke(c,ink,-8,6,0,-8,8,6,-8,6);
                c.fill(-1,-2,2,2,light);c.fill(-1,3,2,5,light);
            }
            case 10 -> {
                stroke(c,ink,-7,-5,-3,-7,3,-7,7,-5,7,4,3,7,-3,7,-7,4,-7,-5);
                c.fill(-3,-3,-1,4,light);c.fill(1,-3,3,4,light);
            }
            case 11 -> {
                stroke(c,ink,2,-6,2,3,0,6,-4,6,-7,3,-7,0,-4,2);
                diamond(c,2,-6,2,light);
                stroke(c,light,5,-1,7,1,5,3);
            }
        }
        mat.pop();
    }
}
