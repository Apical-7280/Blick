package dev.blick;

import net.minecraft.network.PacketByteBuf;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

/** Pose and aim belong to the same image. Only the compressed bytes cross the game connection. */
record VideoFrame(BlockPos hit, Vec3d eye, float yaw, float pitch, float fov, float aspect, byte[] jpeg) {
    void write(PacketByteBuf out) {
        out.writeBoolean(hit != null);
        out.writeBlockPos(hit == null ? BlockPos.ORIGIN : hit);
        out.writeDouble(eye.x); out.writeDouble(eye.y); out.writeDouble(eye.z);
        out.writeFloat(yaw); out.writeFloat(pitch); out.writeFloat(fov); out.writeFloat(aspect);
        out.writeBytes(jpeg);
    }

    static VideoFrame read(PacketByteBuf in) {
        int size = in.readableBytes() - 49;
        if (size < 4 || size > Wire.MAX_JPEG) return null;
        boolean hasHit = in.readBoolean();
        BlockPos pos = in.readBlockPos();
        Vec3d eye = new Vec3d(in.readDouble(), in.readDouble(), in.readDouble());
        float yaw = in.readFloat(), pitch = in.readFloat(), fov = in.readFloat(), aspect = in.readFloat();
        if (!Double.isFinite(eye.lengthSquared()) || !Float.isFinite(yaw) || !Float.isFinite(pitch)
                || !(fov >= 1 && fov <= 179) || !(aspect >= .1 && aspect <= 12)) return null;
        byte[] jpeg = new byte[size];
        in.readBytes(jpeg);
        return new VideoFrame(hasHit ? pos : null, eye, yaw, pitch, fov, aspect, jpeg);
    }
}
