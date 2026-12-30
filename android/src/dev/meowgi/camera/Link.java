package dev.meowgi.camera;

import android.app.Application;
import android.app.job.*;
import android.content.*;
import android.os.Build;
import android.os.SystemClock;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.JSONObject;

public final class Link extends Application {
    static final int JOB=4707;
    SharedPreferences prefs;
    Spool queue;
    volatile Wire.Peer peer;
    volatile boolean foreground, connected, finalizing;
    volatile long jobUntil;
    volatile String notice="", videoProgress="", error="";
    volatile long noticeUntil;
    final Object wake=new Object();
    final BlockingQueue<Command> commands=new LinkedBlockingQueue<>();
    final ConcurrentHashMap<String,Command> fresh=new ConcurrentHashMap<>();
    final Set<Wire> sockets=ConcurrentHashMap.newKeySet();
    final ExecutorService disk=Executors.newSingleThreadExecutor();
    final ExecutorService network=Executors.newCachedThreadPool();
    private final Map<String,Long> retry=new ConcurrentHashMap<>();
    private String device;
    private volatile int revision;

    static class Command {
        final String id, action;
        final long time;
        final int count;
        final CountDownLatch ready=new CountDownLatch(1);
        volatile String ticket="";
        Command(String key,String mode,int n) {
            id=key; action=mode; count=n; time=SystemClock.elapsedRealtime();
        }
        long age() { return SystemClock.elapsedRealtime()-time; }
    }

    @Override public void onCreate() {
        super.onCreate();
        prefs=getSharedPreferences("computer", MODE_PRIVATE);
        device=prefs.getString("device",Spool.id());
        prefs.edit().putString("device",device).commit();
        if(prefs.contains("token")) peer=new Wire.Peer(prefs.getString("host",""), Wire.PORT,device,
                prefs.getString("pin",""),prefs.getString("token",""));
        try { queue=new Spool(new File(getFilesDir(),"outbox")); }
        catch(Exception e) { error="Storage unavailable · free space and reopen"; return; }
        network.execute(this::control);
        network.execute(()->transfer("jpg"));
        network.execute(()->transfer("mp4"));
        schedule();
    }
    void message(String text) {
        notice=text;
        noticeUntil=SystemClock.elapsedRealtime()+2400;
    }
    synchronized void pair(String host,String pin,String code) throws Exception {
        String token=new Wire.Peer(host,Wire.PORT,device,pin,"").pair(Build.MODEL,code);
        if(!prefs.edit().putString("host",host).putString("pin",pin).putString("token",token).commit())
            throw new IOException("Could not store pairing");
        peer=new Wire.Peer(host,Wire.PORT,device,pin,token);
        restart();
        schedule();
    }
    synchronized void forget() {
        peer=null;
        prefs.edit().remove("host").remove("pin").remove("token").commit();
        restart();
    }
    void restart() {
        connected=false;
        revision++;
        retry.clear();
        fresh.clear();
        commands.clear();
        for(Wire w:sockets) network.execute(w::close);
        signal();
    }
    void setForeground(boolean state) {
        foreground=state;
        if(!state) schedule();
        signal();
    }
    void signal() { synchronized(wake) { wake.notifyAll(); } }
    private void pause(long ms) {
        synchronized(wake) { try { wake.wait(ms); } catch(InterruptedException ignored) {} }
    }
    boolean working() {
        return peer!=null && (foreground || (queue.size()>0 && SystemClock.elapsedRealtime()<jobUntil));
    }
    void schedule() {
        JobScheduler js=getSystemService(JobScheduler.class);
        if(peer==null || queue.size()==0 || js.getPendingJob(JOB)!=null) return;
        js.schedule(new JobInfo.Builder(JOB,new ComponentName(this,DeliveryJob.class))
            .setPersisted(true).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setMinimumLatency(3000).setBackoffCriteria(15000,JobInfo.BACKOFF_POLICY_LINEAR).build());
    }
    void arm(Spool.Item item,String action) {
        if(!connected || action.equals("save") || queue.active()) return;
        Command c=new Command(item.id,action,0);
        fresh.put(item.id,c);
        commands.offer(c);
    }
    void batch(boolean paste) {
        if(!connected) { message("Offline · originals queued"); return; }
        if(queue.count()==0) { message("No session captures"); return; }
        commands.offer(new Command(queue.sid(),paste?"attach":"batch",queue.count()));
    }
    void done(Spool.Item i) throws Exception {
        queue.finish(i);
        schedule();
        signal();
        if(!connected) message("Saved offline · "+queue.size()+" pending");
    }
    void abort(Spool.Item i) {
        queue.abort(i);
        if(i!=null) fresh.remove(i.id);
    }
    private void control() {
        while(true) {
            if(!working()) { pause(10000); continue; }
            int rev=revision;
            Wire wire=null;
            try {
                wire=peer.open("control",0);
                sockets.add(wire);
                if(rev!=revision) continue;
                connected=true;
                error="";
                signal();
                long last=0;
                int pending=-1;
                while(working() && rev==revision) {
                    long now=SystemClock.elapsedRealtime();
                    if(queue.size()!=pending || now-last>3500) {
                        pending=queue.size();last=now;
                        wire.ask(new JSONObject().put("op","ping").put("pending",pending));
                    }
                    Command c=commands.poll(300,TimeUnit.MILLISECONDS);
                    if(c==null) continue;
                    try {
                        if(c.age()>900) continue;
                        if(c.count>0) {
                            JSONObject r=wire.ask(new JSONObject().put("op","batch").put("session",c.id)
                                .put("count",c.count).put("paste",c.action.equals("attach")));
                            message(r.getString("result"));
                        } else {
                            JSONObject r=wire.ask(new JSONObject().put("op","arm").put("id",c.id).put("action",c.action));
                            c.ticket=r.getString("ticket");
                        }
                    } catch(IOException e) {
                        if("Session still uploading".equals(e.getMessage())) message("Still sending · retry batch");
                        else throw e;
                    } finally { c.ready.countDown(); }
                }
            } catch(Exception e) {
                if(e instanceof javax.net.ssl.SSLException) error="Verify computer ID · pair again";
                else if(e.getMessage()!=null && e.getMessage().contains("authorization")) error="Pair again on computer";
            } finally {
                connected=false;
                fresh.clear();
                if(wire!=null) { sockets.remove(wire);wire.close(); }
            }
            if(working()) pause(2000);
        }
    }
    private Spool.Item next(String ext) {
        Spool.Item result=null;
        long now=SystemClock.elapsedRealtime();
        for(Spool.Item i:queue.list()) {
            if(!ext.equals(i.ext) || retry.getOrDefault(i.id,0L)>now) continue;
            if(fresh.containsKey(i.id)) return i;
            if(result==null) result=i;
        }
        return result;
    }
    private void transfer(String ext) {
        boolean video=ext.equals("mp4");
        while(true) {
            if(!working() || !connected) { pause(10000); continue; }
            if(video && next(ext)==null) { pause(900); continue; }
            final int rev=revision;
            Wire wire=null;
            Spool.Item item=null;
            try {
                wire=peer.open(video?"video":"photo",0);
                sockets.add(wire);
                long last=SystemClock.elapsedRealtime();
                while(working() && connected && rev==revision) {
                    item=next(ext);
                    if(item==null) {
                        if(video) break;
                        if(SystemClock.elapsedRealtime()-last>8000) {
                            wire.ask(new JSONObject().put("op","ping"));
                            last=SystemClock.elapsedRealtime();
                        }
                        pause(350);
                        continue;
                    }
                    item.hash();
                    Command c=fresh.remove(item.id);
                    if(c!=null) c.ready.await(600,TimeUnit.MILLISECONDS);
                    String ticket=c!=null && c.age()<3200 ? c.ticket : "";
                    String result=wire.upload(item.meta,item.bytes,ticket,(n,total)->{
                        if(revision!=rev || !working()) throw new IOException("Paused");
                        if(video) videoProgress="Video "+(100*n/total)+"%";
                    });
                    queue.ack(item);
                    retry.remove(item.id);
                    videoProgress=video?"":videoProgress;
                    long ms=(System.nanoTime()-item.start)/1000000L;
                    if(c!=null && ms<4500) message(result+" · "+ms+" ms");
                    else if(queue.size()==0) message("All delivered");
                    last=SystemClock.elapsedRealtime();
                    item=null;
                }
            } catch(Exception e) {
                if(item!=null) {
                    retry.put(item.id,SystemClock.elapsedRealtime()+5000);
                    if(connected && working()) message("Queued · "+shortError(e));
                }
                pause(1200);
            } finally {
                if(video) videoProgress="";
                if(wire!=null) { sockets.remove(wire);wire.close(); }
            }
        }
    }
    static String shortError(Exception e) {
        String m=e.getMessage();
        if(m==null || m.length()>60) return "Check connection & storage";
        return m;
    }
}
