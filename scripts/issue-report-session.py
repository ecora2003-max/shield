"""Mint a single-file upload session; never log credentials or session URI."""
import base64, json, os, pathlib, subprocess, urllib.parse, urllib.request
API="https://www.googleapis.com/drive/v3/files"
UPLOAD="https://www.googleapis.com/upload/drive/v3/files"
NAME="Shield-Diagnose-Bericht.json"
EXPECTED=b'{"schema":"shield-diagnostic/pending","status":"waiting_for_tv_report"}\n'
class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self,*args,**kwargs): return None
opener=urllib.request.build_opener(NoRedirect)
def request(url,method="GET",body=None,headers=None,auth=True):
    headers=dict(headers or {})
    if auth: headers["Authorization"]="Bearer "+os.environ["DRIVE_TOKEN"]
    req=urllib.request.Request(url,data=body,headers=headers,method=method)
    return opener.open(req,timeout=30)
def inspect():
    query=urllib.parse.urlencode({"q":"name = '"+NAME+"' and trashed = false and sharedWithMe = true","fields":"nextPageToken,files(id,name,size,capabilities(canEdit,canModifyContent))","pageSize":50})
    with request(API+"?"+query) as res: files=json.load(res)
    if files.get("nextPageToken") or len(files.get("files",[]))!=1: raise ValueError("No unique report slot")
    f=files["files"][0]
    if not f["capabilities"]["canEdit"] or not f["capabilities"]["canModifyContent"]: raise ValueError("Slot not writable")
    with request(API+"/"+f["id"]+"?alt=media") as res:
        if res.read(4096)!=EXPECTED: raise ValueError("Unexpected preimage; will not touch")
    return f["id"]
def mint(file_id):
    url=UPLOAD+"/"+file_id+"?uploadType=resumable&fields=id,name,size"
    with request(url,"PATCH",b'{}',{"Content-Type":"application/json","X-Upload-Content-Type":"application/json"}) as res:
        uri=res.headers["Location"]
        if urllib.parse.urlsplit(uri).scheme!="https" or urllib.parse.urlsplit(uri).hostname!="www.googleapis.com": raise ValueError("Unexpected session host")
        return uri
def main():
    file_id=inspect()
    # First put the same known synthetic bytes without OAuth; verify both identity and content.
    test=mint(file_id)
    with request(test,"PUT",EXPECTED,{"Content-Type":"application/json"},auth=False) as res:
        if json.load(res).get("id")!=file_id: raise ValueError("Wrong test upload destination")
    if inspect()!=file_id: raise ValueError("Readback failed")
    uri=mint(file_id)
    payload=json.dumps({"mode":"drive-resumable-once","url":uri,"expected_id":file_id}).encode()
    cert=pathlib.Path("scripts/report-handoff-cert.pem")
    encrypted=subprocess.check_output(["openssl","cms","-encrypt","-binary","-aes-256-cbc","-outform","DER",str(cert)],input=payload)
    print("SHIELD_ENCRYPTED_SESSION="+base64.b64encode(encrypted).decode())
if __name__=="__main__":
    try: main()
    except urllib.error.HTTPError as exc:
        print("Drive test failed with HTTP",exc.code)
        raise SystemExit(1)
    except Exception as exc:
        print("Drive test failed:",type(exc).__name__)
        raise SystemExit(1)
