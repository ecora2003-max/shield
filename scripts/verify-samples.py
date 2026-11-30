#!/usr/bin/env python3
"""Validate actual stream dimensions, bit-depth, timing, color transfer and frame count."""
import json, pathlib, subprocess
root=pathlib.Path(__file__).resolve().parents[1]
names={
'avc_1080p60_sdr':('h264',1920,1080,60,8), 'av1_1080p60_sdr':('av1',1920,1080,60,8),
'hevc_4k60_hdr':('hevc',3840,2160,60,10), 'av1_4k60_sdr':('av1',3840,2160,60,8),
'av1_4k60_pq':('av1',3840,2160,60,10), 'av1_1080p120_pq':('av1',1920,1080,120,10),
'hevc_4k120_hdr':('hevc',3840,2160,120,10), 'av1_4k120_pq':('av1',3840,2160,120,10)
}
for name,(codec,w,h,fps,depth) in names.items():
    path=root/'app/src/main/assets'/f'{name}.mp4'
    x=json.loads(subprocess.check_output(['ffprobe','-v','error','-select_streams','v:0','-show_streams','-of','json',str(path)]))['streams'][0]
    assert (x['codec_name'],x['width'],x['height'],x['r_frame_rate'],int(x['nb_frames']))==(codec,w,h,f'{fps}/1',int(fps*1.5)),(name,x)
    assert x['pix_fmt']==('yuv420p10le' if depth==10 else 'yuv420p'),(name,x)
    assert x['color_transfer']==('smpte2084' if depth==10 else 'bt709'),(name,x)
    assert x['color_primaries']==('bt2020' if depth==10 else 'bt709'),(name,x)
    print('PASS',name,codec,w,h,fps,depth,x['color_transfer'],x.get('bit_rate'))
