"""Run from the project root. Requires JDK 17+, Chromium and Python Playwright."""
from http.client import HTTPConnection
from pathlib import Path
from subprocess import Popen, PIPE, run
from urllib.parse import urlsplit
from playwright.sync_api import sync_playwright, expect
import os

def launch(fixed=None):
    args=['java','-Djava.awt.headless=true','-cp','build/test','cn.tongwang.cam.TestHost']
    if fixed is not None: args.append(fixed)
    p=Popen(args,stdin=PIPE,stdout=PIPE,text=True)
    url,pin=p.stdout.readline().strip().split()
    return p,url,pin

def stop(p):
    p.stdin.write('\n')
    p.stdin.flush()
    p.wait(timeout=5)
    assert p.returncode==0

def req(url,path,code=None,headers=None,status=200):
    headers=dict(headers or {})
    c=HTTPConnection(urlsplit(url).netloc,timeout=6)
    if code is not None: headers['X-TW-Pair']='1'
    c.request('GET' if code is None else 'POST',path,body=code,headers=headers)
    r=c.getresponse()
    assert r.status==status,(path,r.status,status)
    cookie=r.getheader('Set-Cookie','').split(';')[0]
    c.close()
    return cookie

def screenshot(pg,name):
    if os.environ.get('SHOTS'):
        pg.screenshot(path=str(Path(os.environ['SHOTS'])/(name+'.png')))

def run_test():
    Path('build/test').mkdir(parents=True,exist_ok=True)
    run(['java','-m','jdk.compiler/com.sun.tools.javac.Main','-encoding','UTF-8','-d','build/test',
        'app/src/main/java/cn/tongwang/cam/StreamServer.java','tests/TestHost.java'],check=True)
    host,url,pin=launch()
    b=None
    try:
        wrong='888888' if pin!='888888' else '111111'
        req(url,'/stream.mjpg',status=401)
        req(url,'/',headers={'Host':'other.lan'},status=403)
        req(url,'/pair',pin,{'Origin':'http://other.lan'},403)
        req(url,'/pair','1',status=400)
        req(url,'/pair',wrong,status=401)
        req(url,'/no-such-file',status=404)
        cookie=req(url,'/pair',pin)
        assert cookie.startswith('tw_session=')
        print('PASS: subnet checks, origin, host, login, anonymous stream denial')
        with sync_playwright() as play:
            b=play.chromium.launch(headless=True,executable_path=os.environ.get('CHROMIUM'),args=['--no-sandbox','--disable-dev-shm-usage'])
            pg=b.new_page(viewport={'width':1100,'height':710})
            pg.set_default_timeout(9000)
            errors=[]
            pg.on('pageerror', lambda e: errors.append(str(e)))
            pg.on('console',lambda c: print(c.type,c.text) if c.type=='warning' else None)
            pg.goto(url)
            expect(pg.locator('#state')).to_contain_text('等待输入访问码')
            screenshot(pg,'login')
            pg.fill('#pin',wrong)
            pg.click('#join')
            expect(pg.locator('#error')).to_contain_text('有误')
            pg.fill('#pin',pin)
            pg.press('#pin','Enter')
            pg.wait_for_selector('#video',state='visible')
            expect(pg.locator('#stats')).to_contain_text('fps')
            print('Browser:',pg.inner_text('#stats'))
            assert pg.eval_on_selector('#video','v=>v.width===360 && v.height===640')
            pg.click('#turn')
            expect(pg.locator('#video')).to_have_attribute('width','640')
            pg.wait_for_timeout(1200)
            screenshot(pg,'viewer')
            pg.click('#full')
            expect(pg.locator('#stage:fullscreen')).to_be_visible()
            pg.evaluate("document.exitFullscreen()")
            pg.reload()
            pg.wait_for_selector('#video',state='visible')
            pg.click('#leave')
            expect(pg.locator('#state')).to_contain_text('等待输入访问码')
            pg.wait_for_timeout(350)
            assert not pg.context.cookies()
            pg.fill('#pin',pin)
            pg.click('#join')
            pg.wait_for_selector('#video',state='visible')
            print('PASS: browser pairing, frame decode, rotation, fullscreen, reload, disconnect, reconnect')
            stop(host)
            pg.wait_for_selector('#video',state='hidden')
            host,url2,pin2=launch()
            assert url==url2
            req(url,'/stream.mjpg',headers={'Cookie':cookie},status=401)
            pg.wait_for_selector('#pin',state='visible')
            pg.set_viewport_size({'width':360,'height':620})
            assert pg.evaluate('document.documentElement.scrollWidth<=360')
            assert not errors,errors
            for _ in range(6):
                req(url,'/pair','xxxxxx',status=401)
            req(url,'/pair',pin2,status=429)
            print('PASS: stop, session invalidation, no stale image, narrow window and code rate limiting')
            stop(host)
            fixed='042709'
            host,addr,a=launch(fixed)
            assert a==fixed
            old=req(addr,'/pair',a)
            stop(host)
            host,addr,bpin=launch(fixed)
            assert a==bpin
            req(addr,'/stream.mjpg',headers={'Cookie':old},status=401)
            assert req(addr,'/pair',fixed)!=old
            pg.goto(addr)
            expect(pg.locator('#state')).to_contain_text('等待输入访问码')
            pg.fill('#pin',fixed)
            pg.press('#pin','Enter')
            pg.wait_for_selector('#video',state='visible')
            stop(host)
            host,addr,updated=launch('009123')
            req(addr,'/pair',fixed,status=401)
            assert req(addr,'/pair',updated)
            print('PASS: persistent PIN, leading zero, fresh cookies and replacement PIN')
            b.close()
    finally:
        if host.poll() is None: stop(host)

if __name__=='__main__':
    run_test()
