package dev.meowgi.camera;

import java.io.*;
import java.nio.file.*;
import java.nio.channels.FileChannel;
import java.text.SimpleDateFormat;
import java.util.*;
import org.json.JSONObject;

/** A ticket exists before capture. Only finalized byte streams leave the phone. */
final class Spool {
    final File dir;
    private final File state;
    private JSONObject session;
    private final Map<String, Item> pending=new LinkedHashMap<>();
    private final Set<String> broken=new HashSet<>();

    static String id() { return UUID.randomUUID().toString().replace("-",""); }

    static final class Item {
        final String id, ext;
        final JSONObject meta;
        final File draft, bytes, info;
        final long start;
        Item(File dir, JSONObject data, long ns) throws Exception {
            start=ns; meta=data;
            id=data.getString("id");
            ext=data.getString("ext");
            draft=new File(dir,id+".writing");
            bytes=new File(dir,id+".media");
            info=new File(dir,id+".json");
        }
        void hash() throws Exception {
            if(!meta.has("sha")) meta.put("size",bytes.length()).put("sha",Wire.digest(bytes));
        }
    }
    private static JSONObject read(File path) throws Exception {
        return new JSONObject(new String(Files.readAllBytes(path.toPath()),"UTF-8"));
    }
    private void sync() throws IOException {
        try(FileChannel c=FileChannel.open(dir.toPath(), StandardOpenOption.READ)) { c.force(true); }
    }
    private void write(File path, JSONObject m) throws Exception {
        File tmp=new File(dir,path.getName()+".tmp");
        try (FileOutputStream f=new FileOutputStream(tmp)) {
            f.write(m.toString().getBytes("UTF-8"));
            f.getFD().sync();
        }
        if(!tmp.renameTo(path)) throw new IOException("Queue write failed");
        sync();
    }
    Spool(File path) throws Exception {
        dir=path;
        if(!dir.mkdirs() && !dir.isDirectory()) throw new IOException("Queue unavailable");
        state=new File(dir,"session");
        session=state.exists()?read(state):new JSONObject();
        File[] files=dir.listFiles();
        if(files==null) throw new IOException("Queue unavailable");
        Arrays.sort(files,Comparator.comparingLong(File::lastModified));
        for(File file:files) {
            String n=file.getName();
            if(n.endsWith(".json")) {
                try {
                    Item i=new Item(dir,read(file),0);
                    if(i.bytes.isFile()) {
                        pending.put(i.id,i);
                        if(!sid().isEmpty() && sid().equals(i.meta.optString("session"))
                              && count()<i.meta.getInt("seq")) {
                            session.put("count",i.meta.getInt("seq"));
                            write(state,session);
                        }
                    }
                    else if(i.draft.length()>0) broken.add(i.id);
                    else file.delete();
                } catch(Exception e) { broken.add(n.substring(0,n.length()-5)); }
            } else if(n.endsWith(".media") && !new File(dir,n.replace(".media",".json")).exists()) {
                file.delete(); // receipt committed before cleanup
            }
        }
    }
    synchronized boolean active() { return session.optBoolean("active"); }
    synchronized int count() { return session.optInt("count"); }
    synchronized String sid() { return session.optString("sid",""); }
    synchronized int size() { return pending.size(); }
    synchronized int interrupted() { return broken.size(); }
    synchronized List<String> interruptedIds() { return new ArrayList<>(broken); }
    synchronized List<Item> list() { return new ArrayList<>(pending.values()); }
    synchronized void toggle() throws Exception {
        JSONObject m;
        if(active()) m=new JSONObject(session.toString()).put("active",false);
        else m=new JSONObject().put("active",true).put("sid",id()).put("count",0)
            .put("stamp",new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(new Date()));
        write(state,m);
        session=m;
    }
    synchronized Item begin(String ext) throws Exception {
        long start=System.nanoTime();
        if(dir.getUsableSpace()<32L*1024*1024) throw new IOException("Storage low");
        JSONObject data=new JSONObject().put("id",id()).put("taken",System.currentTimeMillis())
            .put("ext",ext).put("session",active()?sid():"").put("seq",active()?count()+1:0)
            .put("stamp",session.optString("stamp",""));
        Item i=new Item(dir,data,start);
        write(i.info,data);
        return i;
    }
    synchronized void finish(Item i) throws Exception {
        if(i.draft.length()<4) throw new IOException("Empty capture");
        try(RandomAccessFile f=new RandomAccessFile(i.draft,"rw")) { f.getFD().sync(); }
        if(!i.draft.renameTo(i.bytes)) throw new IOException("Finalization failed");
        sync();
        if(!i.meta.getString("session").isEmpty() && sid().equals(i.meta.getString("session"))) {
            session.put("count",Math.max(count(), i.meta.getInt("seq")));
            write(state,session);
        }
        pending.put(i.id,i);
    }
    synchronized void abort(Item i) {
        if(i==null) return;
        if(i.bytes.exists()) pending.put(i.id,i);
        else if(i.draft.length()>0) broken.add(i.id);
        else { i.draft.delete(); i.info.delete(); }
    }
    synchronized void ack(Item i) throws IOException {
        if(!i.info.delete()) throw new IOException("Cannot mark delivered");
        sync();
        pending.remove(i.id);
        i.bytes.delete();
    }
}
