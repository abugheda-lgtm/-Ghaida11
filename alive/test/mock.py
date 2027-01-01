"""Stands in for Google's API: checks each request against the documented shape and returns a test clip."""
import base64,json,subprocess,time
from http.server import *
N=0;polls={}
def log(*a): print(*a,flush=True)
class H(BaseHTTPRequestHandler):
    def log_message(s,*a): pass
    def out(s,code,o,t='application/json',**h):
        b=o if isinstance(o,bytes) else json.dumps(o).encode();s.send_response(code);s.send_header('Content-Type',t);s.send_header('Content-Length',str(len(b)))
        for k,v in h.items():s.send_header(k,v)
        s.end_headers();s.wfile.write(b)
    def ok(s): return s.headers.get('x-goog-api-key')=='GOODKEY123456'
    def do_GET(s):
        log('GET',s.path,'key' if s.ok() else 'nokey')
        if s.path.startswith('/blob'): return s.out(200,open('clip.mp4','rb').read(),'video/mp4')
        if not s.ok(): return s.out(400,{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT","details":[{"reason":"API_KEY_INVALID"}]}})
        if ':download' in s.path: return s.out(302,b'',Location='/blob')
        if '/files/' in s.path:
            polls[s.path]=polls.get(s.path,0)+1;return s.out(200,{"name":"files/abc","state":"PROCESSING" if polls[s.path]<2 else "ACTIVE"})
        s.out(200,{"name":"models/x"})
    def do_POST(s):
        global N;N+=1;r=json.loads(s.rfile.read(int(s.headers['Content-Length'])));im,tx=r['input']
        open(f'shots/sent{N}.jpg','wb').write(base64.b64decode(im['data']));size=subprocess.run(['identify','-format','%wx%h',f'shots/sent{N}.jpg'],capture_output=True,text=True).stdout
        log('POST',N,s.path,s.ok(),r['model'],r['store'],r['response_format'],r['generation_config'],im['mime_type'],size,tx['text'][:230].replace('\n',' '))
        time.sleep(6)
        v={"type":"video","mime_type":"video/mp4"}
        if N==1: v['uri']='https://generativelanguage.googleapis.com/v1beta/files/abc:download?alt=media'
        elif N==2: v['data']=base64.b64encode(open('clip.mp4','rb').read()).decode()
        elif N==3: return s.out(200,{"status":"failed","steps":[]})
        else: return s.out(429,{"error":{"code":429,"message":"Quota exceeded for free_tier_requests","status":"RESOURCE_EXHAUSTED"}})
        s.out(200,{"id":"v1_x","status":"completed","object":"interaction","steps":[{"type":"thought"},{"type":"model_output","content":[v]}]})
ThreadingHTTPServer(('0.0.0.0',8099),H).serve_forever()
