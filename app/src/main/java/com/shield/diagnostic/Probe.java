package com.shield.diagnostic;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.FeatureInfo;
import android.media.*;
import android.net.*;
import android.os.*;
import android.view.Display;
import android.view.WindowManager;
import android.opengl.*;
import org.json.*;
import java.util.*;

final class Probe {
    static JSONObject obj(Object... pairs) {
        JSONObject o = new JSONObject();
        for (int i=0;i<pairs.length;i+=2) put(o,(String)pairs[i],pairs[i+1]);
        return o;
    }
    static void put(JSONObject o,String k,Object v) {
        try { o.put(k,v == null ? JSONObject.NULL : v); } catch(JSONException e) { throw new IllegalStateException(e); }
    }
    static JSONObject err(Throwable t) { return obj("error",t.getClass().getSimpleName(),"message",String.valueOf(t.getMessage())); }
    static JSONArray ints(int[] a) { JSONArray j=new JSONArray(); for(int v:a)j.put(v);return j; }
    static JSONArray strs(String[] a) { return new JSONArray(Arrays.asList(a)); }
    static JSONObject display(Activity a) {
        Display d=a.getWindowManager().getDefaultDisplay();
        Display.Mode m=d.getMode();
        JSONArray modes=new JSONArray();
        for(Display.Mode x:d.getSupportedModes())modes.put(mode(x));
        JSONObject out=obj("current_mode",mode(m),"supported_modes",modes,"refresh_hz",d.getRefreshRate(),
            "app_display_size",a.getResources().getDisplayMetrics().widthPixels+"x"+a.getResources().getDisplayMetrics().heightPixels);
        if(Build.VERSION.SDK_INT>=24) {
            Display.HdrCapabilities h=d.getHdrCapabilities();
            put(out,"hdr_types",ints(h.getSupportedHdrTypes()));
            JSONArray names=new JSONArray();
            for(int x:h.getSupportedHdrTypes()) names.put(x==1?"Dolby Vision":x==2?"HDR10":x==3?"HLG":x==4?"HDR10+":String.valueOf(x));
            put(out,"hdr_names",names);
            put(out,"hdr_max_luminance",h.getDesiredMaxLuminance());
            put(out,"hdr_min_luminance",h.getDesiredMinLuminance());
        }
        if(Build.VERSION.SDK_INT>=26)put(out,"wide_color_gamut",d.isWideColorGamut());
        return out;
    }
    static JSONObject mode(Display.Mode m) {
        return obj("id",m.getModeId(),"width",m.getPhysicalWidth(),"height",m.getPhysicalHeight(),"hz",m.getRefreshRate());
    }
    static JSONObject system(Context c) {
        ActivityManager.MemoryInfo mi=new ActivityManager.MemoryInfo();
        ((ActivityManager)c.getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(mi);
        JSONObject r=obj("manufacturer",Build.MANUFACTURER,"brand",Build.BRAND,"model",Build.MODEL,"device",Build.DEVICE,
          "product",Build.PRODUCT,"board",Build.BOARD,"hardware",Build.HARDWARE,
          "sdk",Build.VERSION.SDK_INT,"android",Build.VERSION.RELEASE,"abis",strs(Build.SUPPORTED_ABIS),
          "abis32",strs(Build.SUPPORTED_32_BIT_ABIS),"abis64",strs(Build.SUPPORTED_64_BIT_ABIS),
          "process_64_bit",android.os.Process.is64Bit(),"cores",Runtime.getRuntime().availableProcessors(),"ram_bytes",mi.totalMem,
          "available_ram_bytes",mi.availMem);
        if(Build.VERSION.SDK_INT>=31) {put(r,"soc_manufacturer",Build.SOC_MANUFACTURER);put(r,"soc_model",Build.SOC_MODEL);}
        JSONArray features=new JSONArray();
        for(FeatureInfo f:c.getPackageManager().getSystemAvailableFeatures()){
            if(f.name!=null&&(f.name.contains("vulkan")||f.name.contains("leanback")||f.name.contains("hdmi")||f.name.contains("opengles")))
                features.put(obj("name",f.name,"version",f.version));
            else if(f.reqGlEsVersion!=0)features.put(obj("gles_version",f.getGlEsVersion()));
        }
        put(r,"features",features);
        JSONObject apps=new JSONObject();
        for(String p:new String[]{"com.nvidia.geforcenow","com.nvidia.tegrazone3"}) {
            try{PackageInfo i=c.getPackageManager().getPackageInfo(p,0);put(apps,p,obj("installed",true,"version",i.versionName,"version_code",Build.VERSION.SDK_INT>=28?i.getLongVersionCode():i.versionCode));}
            catch(PackageManager.NameNotFoundException e){put(apps,p,obj("installed_or_visible",false));}
        }
        put(r,"nvidia_apps",apps);return r;
    }
    static JSONObject graphics() {
        EGLDisplay d=EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY); EGLContext c=EGL14.EGL_NO_CONTEXT; EGLSurface s=EGL14.EGL_NO_SURFACE;
        try {
            if(!EGL14.eglInitialize(d,new int[1],0,new int[1],0))return obj("error","eglInitialize failed");
            EGLConfig[] cfg=new EGLConfig[1]; int[] n=new int[1];
            if(!EGL14.eglChooseConfig(d,new int[]{EGL14.EGL_RENDERABLE_TYPE,EGL14.EGL_OPENGL_ES2_BIT,EGL14.EGL_SURFACE_TYPE,EGL14.EGL_PBUFFER_BIT,EGL14.EGL_NONE},0,cfg,0,1,n,0)||n[0]==0)return obj("error","no EGL config");
            c=EGL14.eglCreateContext(d,cfg[0],EGL14.EGL_NO_CONTEXT,new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION,2,EGL14.EGL_NONE},0);
            s=EGL14.eglCreatePbufferSurface(d,cfg[0],new int[]{EGL14.EGL_WIDTH,16,EGL14.EGL_HEIGHT,16,EGL14.EGL_NONE},0);
            if(!EGL14.eglMakeCurrent(d,s,s,c))return obj("error","eglMakeCurrent failed");
            return obj("vendor",GLES20.glGetString(GLES20.GL_VENDOR),"renderer",GLES20.glGetString(GLES20.GL_RENDERER),"version",GLES20.glGetString(GLES20.GL_VERSION),
                "egl_extensions",EGL14.eglQueryString(d,EGL14.EGL_EXTENSIONS));
        } catch(Throwable t){return err(t);} finally {
            if(d!=EGL14.EGL_NO_DISPLAY){EGL14.eglMakeCurrent(d,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_CONTEXT);
                if(s!=EGL14.EGL_NO_SURFACE)EGL14.eglDestroySurface(d,s);if(c!=EGL14.EGL_NO_CONTEXT)EGL14.eglDestroyContext(d,c);EGL14.eglTerminate(d);}
        }
    }
    static final String[] VIDEO_MIMES={"video/av01","video/hevc","video/avc","video/x-vnd.on2.vp9"};
    static boolean requestedVideo(String mime){for(String m:VIDEO_MIMES)if(m.equalsIgnoreCase(mime))return true;return false;}
    static boolean hardware(MediaCodecInfo i){return Build.VERSION.SDK_INT>=29?i.isHardwareAccelerated():!(i.getName().startsWith("OMX.google.")||i.getName().startsWith("c2.android.")||i.getName().startsWith("c2.google."));}
    static JSONArray codecs() {
        JSONArray list=new JSONArray();
        for(MediaCodecInfo i:new MediaCodecList(MediaCodecList.ALL_CODECS).getCodecInfos()) {
            if(i.isEncoder())continue;
            for(String mime:i.getSupportedTypes()) {
                boolean video=requestedVideo(mime);
                if(!video&&!mime.equals("audio/eac3")&&!mime.equals("audio/eac3-joc")&&!mime.equals("audio/ac3")&&!mime.equals("audio/true-hd")&&!mime.equals("audio/vnd.dts")&&!mime.equals("audio/vnd.dts.hd"))continue;
                JSONObject row=obj("name",i.getName(),"mime",mime,"hardware",hardware(i),"hardware_classification",Build.VERSION.SDK_INT>=29?"Android API":"name heuristic");
                if(Build.VERSION.SDK_INT>=29){put(row,"vendor",i.isVendor());put(row,"alias",i.isAlias());}
                try {
                    MediaCodecInfo.CodecCapabilities c=i.getCapabilitiesForType(mime);
                    JSONArray profiles=new JSONArray();for(MediaCodecInfo.CodecProfileLevel p:c.profileLevels)profiles.put(obj("profile",p.profile,"level",p.level));
                    put(row,"profile_levels",profiles);
                    if(video){
                        put(row,"color_formats",ints(c.colorFormats));
                        JSONObject ft=new JSONObject();
                        for(String f:new String[]{"adaptive-playback","low-latency","secure-playback","tunneled-playback","partial-frame","frame-parsing","dynamic-color-aspects"})
                            put(ft,f,c.isFeatureSupported(f));
                        put(row,"features",ft);
                        MediaCodecInfo.VideoCapabilities v=c.getVideoCapabilities();
                        put(row,"bitrate_range",v.getBitrateRange().toString());
                        put(row,"width_range",v.getSupportedWidths().toString());put(row,"height_range",v.getSupportedHeights().toString());
                        put(row,"width_alignment",v.getWidthAlignment()); put(row,"height_alignment",v.getHeightAlignment());
                        if(Build.VERSION.SDK_INT>=29) put(row,"performance_points",String.valueOf(v.getSupportedPerformancePoints()));
                        JSONArray matrix=new JSONArray();
                        for(int[] wh:new int[][]{{1280,720},{1920,1080},{2560,1440},{3840,2160}})for(int rate:new int[]{30,60,90,120}) {
                            JSONObject q=obj("width",wh[0],"height",wh[1],"fps",rate,"size_rate_supported",v.areSizeAndRateSupported(wh[0],wh[1],rate));
                            try{put(q,"achievable_fps",String.valueOf(v.getAchievableFrameRatesFor(wh[0],wh[1])));}catch(Throwable ignored){}
                            for(int depth:new int[]{8,10}){
                                MediaFormat fmt=MediaFormat.createVideoFormat(mime,wh[0],wh[1]);
                                fmt.setInteger(MediaFormat.KEY_FRAME_RATE,rate);
                                int profile=profile(mime,depth);
                                if(profile>=0)fmt.setInteger(MediaFormat.KEY_PROFILE,profile);
                                if(depth==10){fmt.setInteger(MediaFormat.KEY_COLOR_STANDARD,MediaFormat.COLOR_STANDARD_BT2020);fmt.setInteger(MediaFormat.KEY_COLOR_TRANSFER,MediaFormat.COLOR_TRANSFER_ST2084);}
                                try{put(q,depth==8?"format_8bit":"format_10bit_pq",profile>=0&&c.isFormatSupported(fmt));}
                                catch(Throwable e){put(q,depth==8?"format_8bit_error":"format_10bit_error",err(e));}
                            }
                            matrix.put(q);
                        }
                        put(row,"mode_matrix",matrix);
                    } else {
                        MediaCodecInfo.AudioCapabilities ac=c.getAudioCapabilities();
                        put(row,"max_channels",ac.getMaxInputChannelCount());put(row,"sample_rate_ranges",String.valueOf(Arrays.toString(ac.getSupportedSampleRateRanges())));
                    }
                }catch(Throwable e){put(row,"error",err(e));}
                list.put(row);
            }
        }
        return list;
    }
    static int profile(String mime,int depth){
        if(mime.equals("video/av01"))return depth==8?MediaCodecInfo.CodecProfileLevel.AV1ProfileMain8:MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10;
        if(mime.equals("video/hevc"))return depth==8?MediaCodecInfo.CodecProfileLevel.HEVCProfileMain:MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10;
        if(mime.equals("video/avc"))return depth==8?MediaCodecInfo.CodecProfileLevel.AVCProfileHigh:MediaCodecInfo.CodecProfileLevel.AVCProfileHigh10;
        if(mime.equals("video/x-vnd.on2.vp9"))return depth==8?MediaCodecInfo.CodecProfileLevel.VP9Profile0:MediaCodecInfo.CodecProfileLevel.VP9Profile2;
        return -1;
    }
    static JSONObject audio(Context ctx){
        AudioManager am=(AudioManager)ctx.getSystemService(Context.AUDIO_SERVICE);
        JSONArray devices=new JSONArray();
        for(AudioDeviceInfo d:am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)){
            JSONObject x=obj("type",d.getType(),"name",String.valueOf(d.getProductName()),"encodings",ints(d.getEncodings()),
                "channel_counts",ints(d.getChannelCounts()),"channel_masks",ints(d.getChannelMasks()),"channel_index_masks",ints(d.getChannelIndexMasks()),"sample_rates",ints(d.getSampleRates()));
            if(Build.VERSION.SDK_INT>=31){
                JSONArray profiles=new JSONArray();
                for(AudioProfile p:d.getAudioProfiles())profiles.put(obj("encoding",p.getFormat(),"sample_rates",ints(p.getSampleRates()),"channel_masks",ints(p.getChannelMasks()),"channel_index_masks",ints(p.getChannelIndexMasks())));
                put(x,"profiles",profiles);
            }
            devices.put(x);
        }
        JSONArray tests=new JSONArray();
        int[][] masks={{AudioFormat.CHANNEL_OUT_STEREO,2},{AudioFormat.CHANNEL_OUT_5POINT1,6},{AudioFormat.CHANNEL_OUT_7POINT1_SURROUND,8},{AudioFormat.CHANNEL_OUT_7POINT1POINT2,10},{AudioFormat.CHANNEL_OUT_7POINT1POINT4,12}};
        Object[][] formats={{"PCM 16-bit",AudioFormat.ENCODING_PCM_16BIT},{"PCM float",AudioFormat.ENCODING_PCM_FLOAT},{"AC3",AudioFormat.ENCODING_AC3},
            {"E-AC3",AudioFormat.ENCODING_E_AC3},{"E-AC3 JOC / Atmos",AudioFormat.ENCODING_E_AC3_JOC},{"Dolby TrueHD",AudioFormat.ENCODING_DOLBY_TRUEHD},
            {"Dolby MAT",AudioFormat.ENCODING_DOLBY_MAT},{"DTS",AudioFormat.ENCODING_DTS},{"DTS-HD",AudioFormat.ENCODING_DTS_HD}};
        AudioAttributes aa=new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build();
        for(Object[] en:formats)for(int[] mask:masks){
            JSONObject r=obj("encoding",en[0],"encoding_id",en[1],"channel_count",mask[1],"channel_mask",mask[0],"sample_rate",48000);
            try{
                AudioFormat f=new AudioFormat.Builder().setEncoding((int)en[1]).setChannelMask(mask[0]).setSampleRate(48000).build();
                if(Build.VERSION.SDK_INT>=29)put(r,"direct_playback_supported",AudioTrack.isDirectPlaybackSupported(f,aa));
                else put(r,"direct_playback_supported",JSONObject.NULL);
                if(Build.VERSION.SDK_INT>=33)put(r,"direct_playback_flags",AudioManager.getDirectPlaybackSupport(f,aa));
                if((int)en[1]==AudioFormat.ENCODING_PCM_16BIT)put(r,"min_buffer_bytes",AudioTrack.getMinBufferSize(48000,mask[0],AudioFormat.ENCODING_PCM_16BIT));
            }catch(Throwable t){put(r,"error",err(t));}
            tests.put(r);
        }
        JSONObject o=obj("outputs",devices,"direct_playback_matrix",tests,"note","Capability queries only; JOC/MAT Atmos object metadata not equivalent to a 10-channel PCM stream; no acoustic channel verification.");
        if(Build.VERSION.SDK_INT>=32)try{
            Spatializer s=am.getSpatializer();put(o,"spatializer",obj("available",s.isAvailable(),"enabled",s.isEnabled(),"immersive_level",s.getImmersiveAudioLevel()));
        }catch(Throwable t){put(o,"spatializer_error",err(t));}
        return o;
    }
    static JSONObject network(Context c){
        ConnectivityManager cm=(ConnectivityManager)c.getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkCapabilities n=cm.getNetworkCapabilities(cm.getActiveNetwork());
        if(n==null)return obj("active",false);
        return obj("active",true,"wifi",n.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),"ethernet",n.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
            "internet",n.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),"validated",n.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
            "downlink_estimate_kbps",n.getLinkDownstreamBandwidthKbps(),"uplink_estimate_kbps",n.getLinkUpstreamBandwidthKbps(),
            "note","Android link estimate only, not a GeForce NOW end-to-end network test.");
    }
}
