package dev.blick;

/** All encoded sizes have the same projection and 8-byte-aligned BGR rows. */
enum FrameSize {
    FULL(Wire.WIDTH,Wire.HEIGHT),MEDIUM(480,270),SMALL(384,216),TINY(320,180);

    private static final FrameSize[] SUPPORTED=values();
    final int width,height,bytes;
    FrameSize(int w,int h){width=w;height=h;bytes=w*h*3;}

    static FrameSize at(int budget){
        if(budget==0 || budget>=19000)return FULL;
        if(budget>=11500)return MEDIUM;
        return budget>=6200?SMALL:TINY;
    }
    static FrameSize match(int w,int h){
        for(FrameSize size:SUPPORTED)if(size.width==w && size.height==h)return size;
        return null;
    }
}
