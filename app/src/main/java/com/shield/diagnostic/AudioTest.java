package com.shield.diagnostic;
import android.content.Context;
import android.media.*;
import org.json.*;
import static com.shield.diagnostic.Probe.*;

final class AudioTest {
    // Short silent writes verify AudioTrack initialization and report the real routed device.
    // They do not establish correct acoustic mapping or Atmos transport.
    static JSONArray run(Context context) {
        JSONArray results=new JSONArray();
        int[][] masks={{AudioFormat.CHANNEL_OUT_STEREO,2},{AudioFormat.CHANNEL_OUT_5POINT1,6},{AudioFormat.CHANNEL_OUT_7POINT1_SURROUND,8},{AudioFormat.CHANNEL_OUT_7POINT1POINT2,10},{AudioFormat.CHANNEL_OUT_7POINT1POINT4,12}};
        for(int[] mask:masks){
            JSONObject r=obj("channels",mask[1],"mask",mask[0],"sample_rate",48000,"encoding","PCM16","test","silent AudioTrack streaming");
            AudioTrack at=null;
            try{
                int min=AudioTrack.getMinBufferSize(48000,mask[0],AudioFormat.ENCODING_PCM_16BIT);put(r,"min_buffer_bytes",min);
                if(min<=0){put(r,"status","negative_min_buffer");results.put(r);continue;}
                at=new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
                    .setAudioFormat(new AudioFormat.Builder().setChannelMask(mask[0]).setSampleRate(48000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(Math.max(min,4800*mask[1]*2)).build();
                put(r,"initialized",at.getState()==AudioTrack.STATE_INITIALIZED);
                at.play();
                short[] samples=new short[4800*mask[1]];int written=at.write(samples,0,samples.length,AudioTrack.WRITE_NON_BLOCKING);
                android.os.SystemClock.sleep(150);
                put(r,"written_samples",written);put(r,"playback_head_frames",at.getPlaybackHeadPosition());
                AudioDeviceInfo device=at.getRoutedDevice();
                if(device!=null)put(r,"routed_device",obj("name",String.valueOf(device.getProductName()),"type",device.getType()));
                if(android.os.Build.VERSION.SDK_INT>=24)put(r,"underrun_count",at.getUnderrunCount());
                put(r,"status",written>0?"track_accepted_pcm":"write_not_accepted");
            }catch(Throwable t){put(r,"status","error");put(r,"error",err(t));}
            finally{if(at!=null){try{at.stop();}catch(Throwable ignored){}try{at.release();}catch(Throwable ignored){}}}
            results.put(r);
        }
        return results;
    }
}
