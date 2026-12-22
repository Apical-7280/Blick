package dev.blick;

import net.minecraft.network.PacketByteBuf;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Vector4f;

/** The ray through a pixel is center + right*ndcX + up*ndcY.
 * Derive it from the exact world pass, including dynamic FOV and view bob. */
record FrameAxes(Vec3d offset,Vec3d center,Vec3d right,Vec3d up) {
    static final int BYTES=48;
    static FrameAxes perspective(float yaw,float pitch,float fov,float aspect){
        Vec3d f=Vec3d.fromPolar(pitch,yaw),r=Vec3d.fromPolar(0,yaw+90);
        double k=Math.tan(Math.toRadians(fov*.5));
        return new FrameAxes(Vec3d.ZERO,f,r.multiply(k*aspect),r.crossProduct(f).multiply(k));
    }
    private static Vec3d point(Matrix4f inv,float x,float y,float z,float w){
        Vector4f v=inv.transform(new Vector4f(x,y,z,w));
        return new Vec3d(v.x/v.w,v.y/v.w,v.z/v.w);
    }
    static FrameAxes from(Matrix4f projection,Matrix4f view){
        Matrix4f inv=new Matrix4f(projection).mul(view).invert();
        Vec3d o=point(inv,0,0,1,0),c=point(inv,0,0,0,1);
        double scale=1/c.distanceTo(o);
        var a=new FrameAxes(o,c.subtract(o).multiply(scale),
                point(inv,1,0,0,1).subtract(c).multiply(scale),point(inv,0,1,0,1).subtract(c).multiply(scale));
        return a.valid()?a:null;
    }
    boolean valid(){
        return offset.lengthSquared()<=4 && Math.abs(center.lengthSquared()-1)<.01
                && right.lengthSquared()>1e-8 && right.lengthSquared()<1e6
                && up.lengthSquared()>1e-8 && up.lengthSquared()<1e5
                && Math.abs(center.dotProduct(right.normalize().crossProduct(up.normalize())))>.01;
    }
    Vec3d ray(float x,float y){return center.add(right.multiply(x)).add(up.multiply(y)).normalize();}
    void write(PacketByteBuf out){
        for(var v:new Vec3d[]{offset,center,right,up}){
            out.writeFloat((float)v.x);out.writeFloat((float)v.y);out.writeFloat((float)v.z);
        }
    }
    private static Vec3d vector(PacketByteBuf in){return new Vec3d(in.readFloat(),in.readFloat(),in.readFloat());}
    static FrameAxes read(PacketByteBuf in){
        var a=new FrameAxes(vector(in),vector(in),vector(in),vector(in));
        return a.valid()?a:null;
    }
}
