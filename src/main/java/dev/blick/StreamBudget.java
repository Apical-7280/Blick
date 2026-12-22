package dev.blick;

/** Estimate the sustainable JPEG payload from pictures that actually arrived.
 * A low render rate alone must not trigger congestion control. */
final class StreamBudget {
    static final int MIN=4300,MAX_WINDOW=32;
    private static final int UNLIMITED=Wire.MAX_JPEG*120;
    private int capacity=UNLIMITED,rate,frames,bytes;
    private long start=-1,best=Long.MAX_VALUE,previous,hold,recover;
    private double delay;
    private int flight=3,increases,probes;
    private long lastLatency,lastArrival,runTime,runBytes;
    private boolean stalled;

    // Three initial requests bound the burst on a link of unknown capacity.
    // Servers without the rate extension retain their legacy window.
    int window(){return rate==0?16:flight;}
    void timeout(){
        if(rate==0)return;
        flight=2;stalled=true;start=-1;lastLatency=0;
    }

    static int target(int mbps,int fps){
        return mbps==0?Wire.MAX_JPEG:Math.max(MIN,Math.min(Wire.MAX_JPEG,125000*mbps/Math.max(1,fps)));
    }
    static boolean valid(int bytes){return bytes==0 || bytes>=MIN && bytes<=Wire.MAX_JPEG;}

    // A 4 Mb/s preference can sustain a 60 fps compact picture. At still lower
    // throughput, reduce requests before a queue builds up behind game traffic.
    static int configured(int fps,int mbps){return mbps==4?Math.min(60,fps):fps;}
    int cadence(int fps,int mbps){return Math.min(configured(fps,mbps),Math.max(10,capacity/MIN));}

    int limit(int fps,int mbps){
        if(rate!=fps){rate=fps;start=-1;}
        return stalled?MIN:Math.min(target(mbps,fps),Math.max(MIN,capacity/fps));
    }
    void received(long now,long latency,int length){
        if(rate<=0)return;
        // Grow only as pictures arrive. Leave three slots for render and network jitter.
        if(lastLatency!=0 && (latency<=best+18 || latency<=lastLatency+2)){
            int target=(int)Math.min(MAX_WINDOW,(latency*rate+999)/1000+3);
            flight+=Integer.compare(target,flight);
        }
        if(lastLatency>0 && latency>lastLatency+5){
            runTime+=now-lastArrival;runBytes+=length;increases++;
        }else{runTime=runBytes=increases=0;}
        stalled=false;lastLatency=latency;lastArrival=now;
        if(start<0 || now-start>1800){
            start=now;delay=latency;best=previous=latency;frames=bytes=0;return;
        }
        best=Math.min(best,latency);
        delay+=(latency-delay)*.24;
        frames++;bytes+=length;
        long dt=now-start;
        // A rapid delay increase can fill a low-bandwidth link in less than one
        // normal sampling interval. Estimate from the congested tail alone.
        boolean shock=runTime>=90 && latency>best+65 && (increases>=2 || flight<=3);
        if(dt<350 && !shock)return;
        boolean late=delay>best+50;
        boolean slow=frames*1000L<dt*rate*.91;
        boolean rising=delay>previous+30;
        if(shock || late && (slow || rising) && now>=hold){
            // Keep headroom for game traffic. Judge throughput in bytes per second
            // so switching between 60 and 120 does not double a congested stream.
            int sustainable=(int)Math.max(MIN*10L,shock?runBytes*870/runTime:bytes*870L/dt);
            increases=0;runTime=runBytes=0;
            capacity=Math.min(capacity,sustainable);
            flight=Math.min(flight,(int)(best*Math.min(rate,capacity/MIN)/1000)+3);
            hold=now+Math.max(720,(long)delay*2);
            probes=0;recover=now+1500;
        }else if(!slow && !rising && now>=recover && capacity<UNLIMITED){
            // Probe conservatively twice. Once the larger pictures arrive without
            // extra queueing, recover detail quickly after a temporary slowdown.
            boolean quick=++probes>=3 && delay<best+15 && delay<previous+10;
            capacity=Math.min(UNLIMITED,capacity+capacity/(quick?2:6));
            recover=now+(quick?320:680);
        }
        best=Math.min((long)delay,best+3);
        previous=(long)delay;start=now;frames=bytes=0;
    }
}
