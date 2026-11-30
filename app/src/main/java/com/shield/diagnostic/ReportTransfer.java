package com.shield.diagnostic;

import android.content.Context;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

final class ReportTransfer {
    // Private, optional deploy-time upload configuration. Never checked into source.
    // HTTPS relay must commit a file to the fixed Drive folder and acknowledge its ID.
    static String upload(Context c,byte[] body) {
        try(InputStream in=c.getAssets().open("upload-config.json")){
            byte[] b=new byte[8192]; int n=in.read(b); if(n<=0)return "Automatischer Upload nicht konfiguriert.";
            JSONObject conf=new JSONObject(new String(b,0,n,StandardCharsets.UTF_8));
            if("drive-resumable-once".equals(conf.optString("mode")))return uploadDriveOnce(c,conf,body);
            URL u=new URL(conf.getString("url"));
            if(!"https".equals(u.getProtocol())||u.getUserInfo()!=null)throw new IOException("HTTPS endpoint required");
            HttpsURLConnection cn=(HttpsURLConnection)u.openConnection();
            try{
                cn.setInstanceFollowRedirects(false);
                cn.setConnectTimeout(10000);cn.setReadTimeout(15000);cn.setRequestMethod("POST");cn.setDoOutput(true);
                cn.setRequestProperty("Content-Type","application/json");
                cn.setRequestProperty("Authorization","Bearer "+conf.getString("token"));
                cn.setFixedLengthStreamingMode(body.length);
                try(OutputStream out=cn.getOutputStream()){out.write(body);}
                int code=cn.getResponseCode();
                if(code<200||code>=300)return "Drive-Upload nicht bestätigt (HTTP "+code+").";
                ByteArrayOutputStream out=new ByteArrayOutputStream();
                try(InputStream response=cn.getInputStream()){
                    byte[] buf=new byte[1024];int k;while((k=response.read(buf))!=-1){if(out.size()+k>8192)throw new IOException("Oversized response");out.write(buf,0,k);}
                }
                JSONObject reply=new JSONObject(out.toString("UTF-8"));
                return reply.optBoolean("ok")&&!reply.optString("fileId").isEmpty()?"Drive-Upload bestätigt.":"Drive-Upload nicht bestätigt.";
            }finally{cn.disconnect();}
        }catch(FileNotFoundException e){return "Automatischer Drive-Upload nicht eingerichtet; Bericht lokal gespeichert.";}
        catch(Throwable e){return "Drive-Upload fehlgeschlagen ("+e.getClass().getSimpleName()+"); Bericht lokal gespeichert.";}
    }

    // A Google Drive session URL is a short-lived, single-file capability; no OAuth token
    // or service-account private key is needed on the TV. Never show or log its URL.
    static String uploadDriveOnce(Context c,JSONObject conf,byte[] body)throws Exception {
        if(body.length>2*1024*1024)throw new IOException("Report too large");
        URL url=new URL(conf.getString("url"));
        String expected=conf.getString("expected_id");
        if(!"https".equals(url.getProtocol())||!"www.googleapis.com".equals(url.getHost())||
           !url.getPath().startsWith("/upload/drive/v3/files")||url.getQuery()==null||
           !url.getQuery().contains("upload_id=")||url.getUserInfo()!=null)
            throw new IOException("Unexpected Drive session URL");
        android.content.SharedPreferences prefs=c.getSharedPreferences("shield_upload",Context.MODE_PRIVATE);
        if(prefs.getBoolean("done_"+expected,false))return "Der einmalige Drive-Upload wurde bereits bestätigt; neuer Bericht lokal gespeichert.";
        HttpsURLConnection cn=(HttpsURLConnection)url.openConnection();
        try{
            cn.setInstanceFollowRedirects(false);cn.setConnectTimeout(10000);cn.setReadTimeout(20000);
            cn.setRequestMethod("PUT");cn.setDoOutput(true);cn.setRequestProperty("Content-Type","application/json");
            cn.setFixedLengthStreamingMode(body.length);
            try(OutputStream out=cn.getOutputStream()){out.write(body);}
            int status=cn.getResponseCode();
            if(status!=200&&status!=201)return "Drive-Upload nicht bestätigt (HTTP "+status+"); Bericht lokal gespeichert.";
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            try(InputStream in=cn.getInputStream()){
                byte[] b=new byte[1024];int n;while((n=in.read(b))!=-1){if(out.size()+n>8192)throw new IOException("Oversized response");out.write(b,0,n);}
            }
            JSONObject reply=new JSONObject(out.toString("UTF-8"));
            if(expected.equals(reply.optString("id"))&&reply.optLong("size",-1)==body.length){
                prefs.edit().putBoolean("done_"+expected,true).apply();
                return "Diagnosebericht in Google Drive gespeichert und bestätigt.";
            }
            return "Drive-Upload nicht eindeutig bestätigt; Bericht lokal gespeichert.";
        }finally{cn.disconnect();}
    }

    static class LanShare implements AutoCloseable {
        final ServerSocket server; final String token, url; final byte[] report;
        LanShare(byte[] report)throws IOException{
            InetAddress address=null;
            Enumeration<NetworkInterface> interfaces=NetworkInterface.getNetworkInterfaces();
            while(interfaces.hasMoreElements()){
                NetworkInterface ni=interfaces.nextElement();if(!ni.isUp()||ni.isLoopback())continue;
                Enumeration<InetAddress> ips=ni.getInetAddresses();while(ips.hasMoreElements()){
                    InetAddress ip=ips.nextElement();if(ip instanceof Inet4Address&&ip.isSiteLocalAddress()){address=ip;break;}
                }
                if(address!=null)break;
            }
            if(address==null)throw new IOException("Kein lokales IPv4-Netz verfügbar");
            server=new ServerSocket();server.bind(new InetSocketAddress(address,0));
            byte[] random=new byte[16];new SecureRandom().nextBytes(random);
            StringBuilder key=new StringBuilder();for(byte b:random)key.append(String.format(Locale.ROOT,"%02x",b&255));token=key.toString();
            url="http://"+address.getHostAddress()+":"+server.getLocalPort()+"/"+token;
            this.report=report;
        }
        void serve(Runnable completed){
            new Thread(()->{
                long expires=System.currentTimeMillis()+300000L;
                try{
                    server.setSoTimeout(2000);
                    while(!server.isClosed()&&System.currentTimeMillis()<expires){
                        try(Socket s=server.accept()){
                            s.setSoTimeout(2500);
                            // bounded line to prevent oversized requests.
                            InputStream in=s.getInputStream();ByteArrayOutputStream line=new ByteArrayOutputStream();
                            int ch;while((ch=in.read())!=-1&&ch!='\n'&&line.size()<2048)line.write(ch);
                            String request=line.toString("US-ASCII").trim();
                            OutputStream out=s.getOutputStream();
                            if(request.equals("GET /"+token+" HTTP/1.1")||request.equals("GET /"+token+" HTTP/1.0")){
                                String header="HTTP/1.1 200 OK\r\nContent-Type: application/json; charset=UTF-8\r\nContent-Disposition: attachment; filename=shield-diagnose.json\r\nCache-Control: no-store\r\nConnection: close\r\nContent-Length: "+report.length+"\r\n\r\n";
                                out.write(header.getBytes(StandardCharsets.US_ASCII));out.write(report);out.flush();break;
                            }else{out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));}
                        }catch(SocketTimeoutException ignored){}
                    }
                }catch(IOException ignored){}finally{close();completed.run();}
            },"shield-lan-export").start();
        }
        public void close(){try{server.close();}catch(IOException ignored){}}
    }
}
