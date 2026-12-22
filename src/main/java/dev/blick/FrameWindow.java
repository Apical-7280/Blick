package dev.blick;

import java.util.ArrayDeque;
import java.util.UUID;

/** The render and network threads share only this bounded list of issued frame tokens.
 * A delayed packet must match the connection, source, active session and request. */
final class FrameWindow {
    private final ArrayDeque<Long> inFlight=new ArrayDeque<>(StreamBudget.MAX_WINDOW);
    private record Packet(long at,int bytes){}
    private final ArrayDeque<Packet> traffic=new ArrayDeque<>();
    private Object connection;
    private UUID source;
    private long session,lastIssued=Long.MIN_VALUE;
    private int bytes;
    private StreamBudget budget=new StreamBudget();

    synchronized long begin(Object connection,UUID source){
        this.connection=connection;this.source=source;
        inFlight.clear();traffic.clear();bytes=0;
        budget=new StreamBudget();
        return ++session;
    }

    synchronized boolean request(long now){
        while(!inFlight.isEmpty() && now-inFlight.getFirst()>Wire.MAX_AGE_MS){
            inFlight.removeFirst();
            budget.timeout();
        }
        if(source==null || inFlight.size()>=budget.window() || now<=lastIssued)return false;
        lastIssued=now;
        inFlight.addLast(now);
        return true;
    }

    synchronized boolean contains(long token){return inFlight.contains(token);}
    synchronized int cadence(int rate,int mbps){return budget.cadence(rate,mbps);}
    synchronized int budget(int rate,int mbps){return budget.limit(rate,mbps);}

    synchronized long accept(Object connection,UUID source,long token,long now,int size){
        if(this.connection!=connection || !source.equals(this.source) || !inFlight.contains(token))return -1;
        while(!inFlight.isEmpty() && inFlight.getFirst()<=token)inFlight.removeFirst();
        expire(now);
        traffic.addLast(new Packet(now,size));
        bytes+=size;
        if(now-token>Wire.MAX_AGE_MS){budget.timeout();return -1;}
        budget.received(now,now-token,size);
        return session;
    }
    private void expire(long now){
        while(!traffic.isEmpty() && now-traffic.getFirst().at>=1000)bytes-=traffic.removeFirst().bytes;
    }
    synchronized int tenthsMbps(long now){
        expire(now);
        return (bytes+6250)/12500;
    }
}
