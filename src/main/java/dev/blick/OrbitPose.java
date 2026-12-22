package dev.blick;

import net.minecraft.network.PacketByteBuf;

/** Relative orbit only. Absolute camera positions never arrive from viewers. */
record OrbitPose(float yaw,float pitch,float radius,float shoulder) {
    OrbitPose(float yaw,float pitch,float radius){this(yaw,pitch,radius,1);}
    OrbitPose onSide(float side){return new OrbitPose(yaw,pitch,radius,side);}
    static final float MIN_PITCH=-28,MAX_PITCH=75,MIN_RADIUS=1.8f,MAX_RADIUS=6;
    static final int BYTES=16;

    boolean valid(){
        // Comparisons also reject non-finite floats.
        return yaw>=-180 && yaw<=180 && pitch>=MIN_PITCH && pitch<=MAX_PITCH
                && radius>=MIN_RADIUS && radius<=MAX_RADIUS && shoulder>=-1 && shoulder<=1;
    }
    static OrbitPose read(PacketByteBuf in){
        if(in.readableBytes()!=BYTES)return null;
        var pose=new OrbitPose(in.readFloat(),in.readFloat(),in.readFloat(),in.readFloat());
        return pose.valid()?pose:null;
    }
    void write(PacketByteBuf out){
        out.writeFloat(yaw);out.writeFloat(pitch);out.writeFloat(radius);out.writeFloat(shoulder);
    }
}
