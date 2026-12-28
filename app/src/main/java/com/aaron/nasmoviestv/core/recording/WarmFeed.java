package com.aaron.nasmoviestv.core.recording;

import java.io.*;
import java.util.ArrayDeque;
import java.util.concurrent.TimeUnit;

/** Bounded, packet-aligned standby. Drop old chunks only before handoff. */
public final class WarmFeed extends InputStream {
    public interface Opener { InputStream open() throws IOException; }
    private final ArrayDeque<byte[]> queue=new ArrayDeque<>();
    private boolean taken, closed, ended;
    private int offset;
    private long last;
    private final Runnable abort;
    public WarmFeed(Opener opener, Runnable abort) {
        this.abort=abort;
        Thread worker=new Thread(() -> {
            try (DataInputStream in=new DataInputStream(opener.open())) {
                while (true) {
                    byte[] chunk=new byte[188*64];
                    in.readFully(chunk);
                    if (chunk[0]!=0x47 || chunk[188]!=0x47 || chunk[376]!=0x47) break;
                    synchronized(this) {
                        while (!closed && taken && queue.size()>=48) wait();
                        if (closed) break;
                        if (queue.size()>=48) queue.removeFirst();
                        queue.add(chunk);
                        last=System.nanoTime();
                        notifyAll();
                    }
                }
            } catch (IOException | RuntimeException ignored) {
                // Standby is optional. A failed connection gets a normal cold retry.
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            finally { synchronized(this) { ended=true; notifyAll(); } }
        },"Sable standby");
        worker.setDaemon(true);
        worker.start();
    }
    public synchronized boolean take() {
        if (ended || closed || queue.isEmpty() || System.nanoTime()-last>TimeUnit.SECONDS.toNanos(3)) return false;
        taken=true;
        return true;
    }
    @Override public synchronized int read(byte[] b,int off,int len) throws IOException {
        if (len==0) return 0;
        while (!closed && !ended && queue.isEmpty()) {
            try { wait(1000); } catch (InterruptedException e) { throw new InterruptedIOException(); }
        }
        if (closed || queue.isEmpty()) return -1;
        byte[] chunk=queue.peekFirst();
        int n=Math.min(len,chunk.length-offset);
        System.arraycopy(chunk,offset,b,off,n);
        offset+=n;
        if (offset==chunk.length) { queue.removeFirst(); offset=0; notifyAll(); }
        return n;
    }
    @Override public int read() throws IOException {
        byte[] one=new byte[1];
        return read(one,0,1)<0 ? -1 : one[0]&255;
    }
    @Override public synchronized void close() {
        if (!closed) { closed=true; queue.clear(); notifyAll(); abort.run(); }
    }
}
