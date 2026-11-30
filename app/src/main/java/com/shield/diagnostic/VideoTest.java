package com.shield.diagnostic;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.*;
import android.os.SystemClock;
import android.view.Surface;
import org.json.*;
import java.nio.ByteBuffer;
import java.util.*;
import static com.shield.diagnostic.Probe.*;

final class VideoTest {
    static final String[] SAMPLES={"avc_1080p60_sdr","av1_1080p60_sdr","hevc_4k60_hdr","av1_4k60_sdr","av1_4k60_pq","av1_1080p120_pq","hevc_4k120_hdr","av1_4k120_pq"};
    interface Stop { boolean getAsBoolean(); }
    static class Candidate {
        final String name; final boolean hw,reported;
        Candidate(String n,boolean h,boolean r){name=n;hw=h;reported=r;}
    }
    static List<Candidate> candidates(MediaFormat f) {
        List<Candidate> result=new ArrayList<>();
        String mime=f.getString(MediaFormat.KEY_MIME);
        for(MediaCodecInfo i:new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()){
            if(i.isEncoder()||!Arrays.asList(i.getSupportedTypes()).contains(mime))continue;
            if(android.os.Build.VERSION.SDK_INT>=29&&i.isAlias())continue;
            try{
                MediaCodecInfo.CodecCapabilities c=i.getCapabilitiesForType(mime);
                if(c.isFeatureRequired("secure-playback")||c.isFeatureRequired("tunneled-playback"))continue;
                result.add(new Candidate(i.getName(),hardware(i),c.isFormatSupported(f)));
            }catch(Throwable ignored){}
        }
        Collections.sort(result,(x,y)->Integer.compare((y.hw?2:0)+(y.reported?1:0),(x.hw?2:0)+(x.reported?1:0)));
        return result;
    }
    static JSONObject run(Context ctx,Surface surface,String sample,boolean cancelled,Stop stop) {
        JSONObject report=obj("sample",sample,"test_type","local short unpaced surface-decoder throughput; not measured TV panel frame delivery");
        if(cancelled||stop.getAsBoolean()){put(report,"status","cancelled");return report;}
        JSONArray attempts=new JSONArray();
        put(report,"attempts",attempts);
        try(AssetFileDescriptor fd=ctx.getAssets().openFd(sample+".mp4")){
            MediaExtractor e=new MediaExtractor();
            MediaFormat fmt;
            try {
                e.setDataSource(fd.getFileDescriptor(),fd.getStartOffset(),fd.getLength());
                fmt=e.getTrackFormat(0);
            }finally{e.release();}
            put(report,"source_format",fmt.toString());
            int fps=fmt.containsKey(MediaFormat.KEY_FRAME_RATE)?fmt.getInteger(MediaFormat.KEY_FRAME_RATE):(sample.contains("120")?120:60);
            int expected=(int)Math.round(fps*1.5);
            put(report,"source_fps",fps);put(report,"expected_frames",expected);
            List<Candidate> choices=candidates(fmt);
            int tries=0;
            for(Candidate c:choices){
                if(stop.getAsBoolean())break;
                if(tries++>=3)break;
                JSONObject r=decode(fd,surface,fmt,c,fps,expected,stop);
                attempts.put(r);
                if(r.optBoolean("eos")&&r.optInt("decoded_frames")>=expected-2){
                    put(report,"status",r.optBoolean("meets_nominal_throughput")?"decoded_at_nominal_rate":"decoded_below_nominal_rate");
                    put(report,"selected_decoder",c.name);put(report,"hardware",c.hw);return report;
                }
            }
            put(report,"status",stop.getAsBoolean()?"cancelled":choices.isEmpty()?"no_decoder":"no_complete_decode");
        }catch(Throwable t){put(report,"status","error");put(report,"error",err(t));}
        return report;
    }
    // Count decoded output buffers and EOS. Render immediately; measured FPS is decoder throughput,
    // not proof of physical presentation rate, HDR appearance, or low-latency network delivery.
    static JSONObject decode(AssetFileDescriptor fd,Surface surface,MediaFormat fmt,Candidate candidate,
                            int fps,int expected,Stop stop){
        JSONObject r=obj("codec",candidate.name,"hardware",candidate.hw,"format_reported_supported",candidate.reported);
        MediaExtractor ex=null; MediaCodec codec=null;
        int decoded=0,queued=0; boolean eos=false,started=false; long start=0,elapsed=0;long first=-1;
        try{
            if(surface==null||!surface.isValid())throw new IllegalStateException("Surface not available");
            ex=new MediaExtractor();ex.setDataSource(fd.getFileDescriptor(),fd.getStartOffset(),fd.getLength());ex.selectTrack(0);
            codec=MediaCodec.createByCodecName(candidate.name);
            long configureStart=SystemClock.elapsedRealtimeNanos();
            codec.configure(fmt,surface,null,0);
            codec.start();started=true;
            put(r,"configure_start_ms",(SystemClock.elapsedRealtimeNanos()-configureStart)/1e6);
            MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
            boolean inputEnded=false;
            start=SystemClock.elapsedRealtimeNanos();
            final long deadline=start+12_000_000_000L;
            while(!eos&&!stop.getAsBoolean()&&surface.isValid()&&SystemClock.elapsedRealtimeNanos()<deadline){
                if(!inputEnded){
                    int in=codec.dequeueInputBuffer(2000);
                    if(in>=0){
                        ByteBuffer buffer=codec.getInputBuffer(in);
                        if(buffer==null)throw new IllegalStateException("Missing input buffer");
                        buffer.clear();int len=ex.readSampleData(buffer,0);
                        if(len<0){codec.queueInputBuffer(in,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);inputEnded=true;}
                        else {codec.queueInputBuffer(in,0,len,ex.getSampleTime(),0);ex.advance();queued++;}
                    }
                }
                int out=codec.dequeueOutputBuffer(info,2000);
                if(out==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED)put(r,"output_format",codec.getOutputFormat().toString());
                else if(out>=0){
                    boolean frame=info.size>0 && (info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0;
                    if(frame){decoded++;if(first<0)first=SystemClock.elapsedRealtimeNanos()-start;}
                    eos=(info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;
                    codec.releaseOutputBuffer(out,frame);
                }
            }
            elapsed=SystemClock.elapsedRealtimeNanos()-start;
        }catch(Throwable e){put(r,"error",err(e));if(start!=0)elapsed=SystemClock.elapsedRealtimeNanos()-start;}
        finally{
            if(codec!=null){if(started)try{codec.stop();}catch(Throwable ignored){}try{codec.release();}catch(Throwable ignored){}}
            if(ex!=null)ex.release();
        }
        double measured=elapsed>0?decoded*1e9/elapsed:0;
        put(r,"queued_samples",queued);put(r,"decoded_frames",decoded);put(r,"eos",eos);put(r,"elapsed_ms",elapsed/1e6);
        put(r,"first_output_ms",first>=0?first/1e6:JSONObject.NULL);put(r,"decode_fps",measured);
        put(r,"meets_nominal_throughput",eos&&decoded>=expected-2&&measured>=fps*0.95);
        return r;
    }
}
