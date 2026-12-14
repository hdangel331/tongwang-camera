package cn.tongwang.cam;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.*;
import java.util.*;
import java.nio.file.*;
import javax.imageio.ImageIO;

/** Desktop-only fixture. Same server and web assets, synthetic moving camera for repeatable tests. */
public final class TestHost {
    private static Inet4Address ip(String s) throws Exception { return (Inet4Address)InetAddress.getByName(s); }
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    public static void main(String[] args) throws Exception {
        check(StreamServer.sameNetwork(ip("192.168.10.1"),ip("192.168.10.255"),24));
        check(!StreamServer.sameNetwork(ip("192.168.1.1"),ip("192.168.10.1"),24));
        check(StreamServer.sameNetwork(ip("10.2.68.8"),ip("10.2.71.254"),21));
        check(!StreamServer.sameNetwork(ip("10.2.68.8"),ip("10.2.72.1"),21));
        check(!StreamServer.sameNetwork(ip("192.168.1.5"),ip("192.168.1.129"),25));
        check(!StreamServer.sameNetwork(ip("192.168.1.5"),ip("8.8.8.8"),0));
        check(StreamServer.sameNetwork(ip("10.0.0.1"),ip("10.0.0.1"),32));
        byte[] page=Files.readAllBytes(Paths.get("app/src/main/assets/index.html"));
        StreamServer server=new StreamServer(ip("127.0.0.1"),8,page,args.length==0 ? null : args[0],()->System.exit(1));
        server.start();
        System.out.println(server.url()+" "+server.code);
        Thread feed=new Thread(()->{
            try {
                BufferedImage img = new BufferedImage(640,360,BufferedImage.TYPE_INT_RGB);
                Graphics2D g=img.createGraphics();
                for(int i=0; !Thread.currentThread().isInterrupted(); i++) {
                    if(server.count()>0) {
                        g.setColor(new Color(29,75,89));g.fillRect(0,0,640,360);
                        g.setColor(new Color(85,209,183));g.fillRect((i*4)%610,70,30,120);
                        g.setColor(Color.WHITE);g.setFont(new Font("SansSerif",Font.BOLD,42));
                        g.drawString("CAMERA   "+i,32,290);
                        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                        ImageIO.write(img,"jpeg",bytes);
                        server.publish(bytes.toByteArray(),90);
                    }
                    Thread.sleep(67);
                }
            } catch(InterruptedException e) { Thread.currentThread().interrupt(); }
            catch(IOException e) { throw new RuntimeException(e); }
        });
        feed.start();
        System.in.read();
        server.close();
        feed.interrupt();
    }
}
