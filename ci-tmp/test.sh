set -x
P=app.aiquota
shot(){ adb exec-out screencap -p > /tmp/$1.png; convert /tmp/$1.png -resize 540x -quality 80 /tmp/$1.jpg; echo "IMG_BEGIN $1"; base64 -w 200 /tmp/$1.jpg; echo "IMG_END $1"; }
prefs(){ adb shell run-as $P cat shared_prefs/ai_quota.xml | python3 -c "
import sys,re,html,json,time
m=re.search(r'name=.snapshots.>(.*?)<',sys.stdin.read(),re.S)
for k,v in json.loads(html.unescape(m[1])).items(): print('SNAP',k,'age_min',round((time.time()*1000-v['updated'])/60000,1),'needsLogin',v['needsLogin'],'err',v['error'])"; }
svc(){ adb shell dumpsys activity services $P | grep -E "ServiceRecord|isForeground|types=" ; }
adb root; sleep 3; adb wait-for-device
adb shell settings put global auto_time_zone 0; adb shell setprop persist.sys.timezone Asia/Taipei
adb shell cmd uimode night yes
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell pm grant $P android.permission.POST_NOTIFICATIONS
seed(){ python3 - $1 > /tmp/ai_quota.xml <<'PY'
import json,time,html,sys
now=int(time.time()*1000);m=60000;age=int(sys.argv[1])
def w(l,u,r,g=None): return dict(label=l,used=u,reset=now+r*m,group=g,models=None)
S={"claude":dict(id="claude",plan="Pro",account=None,windows=[w("5 小時限制",31,120),w("每週 · 所有模型",40,4000)],updated=now-3*m,error=None,needsLogin=False),
"gemini_app":dict(id="gemini_app",plan=None,account=None,windows=[w("目前用量",7,21),w("每週上限",12,1300)],updated=now-29*m,error="Gemini 網頁沒有回應",needsLogin=False),
"google":dict(id="google",plan="Google AI Pro",account="test@example.com",windows=[w("5 小時限制",0,280,"Gemini 模型"),w("每週上限",89,3800,"Gemini 模型"),w("5 小時限制",100,276,"Claude / GPT 模型"),w("每週上限",50,9000,"Claude / GPT 模型")],updated=now-age*m,error=None,needsLogin=False)}
d={"cred_claude":"{}","cred_google":"{}","cred_gemini_app":"{}","snapshots":json.dumps(S)}
d["cred_claude"]=d["cred_google"]=json.dumps(dict(access_token="x",expires_at=0))
print("<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map>"+"".join(f'<string name="{k}">{html.escape(v)}</string>' for k,v in d.items())+"</map>")
PY
adb shell am force-stop $P; adb push /tmp/ai_quota.xml /data/local/tmp/s.xml; adb shell run-as $P mkdir -p shared_prefs; adb shell "run-as $P sh -c 'cat > shared_prefs/ai_quota.xml' < /data/local/tmp/s.xml"; }
echo "=== 1 offline, stale"
adb shell svc wifi disable; adb shell svc data disable; sleep 5
seed 12
adb shell am start -W -n $P/.MainActivity; sleep 12
prefs; svc; shot app1
adb shell input swipe 500 1800 500 600 300; sleep 2; shot app2
adb shell input keyevent HOME; sleep 2; adb shell cmd statusbar expand-notifications; sleep 3; shot notif
adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb shell cat /sdcard/u.xml > /tmp/u.xml
XY=$(python3 -c "
import re
m=[re.search(r'bounds=.\[(\d+),(\d+)\]\[(\d+),(\d+)\]',n) for n in re.findall(r'<node[^>]*已用　[^>]*>',open('/tmp/u.xml').read())]
print(*( ((int(m[0][1])+int(m[0][3]))//2,(int(m[0][2])+int(m[0][4]))//2) if m else (0,0)))"); echo tap $XY
adb shell input tap $XY; sleep 3; shot notif2
adb shell cmd statusbar collapse
echo "=== 2 stale alarm"; adb shell dumpsys alarm | grep -A4 StaleAlarm | head -12
echo "=== 3 back online with app in background, screen on: service must refresh by itself"
adb shell svc wifi enable; adb shell svc data enable; sleep 75
prefs; svc
echo "=== 4 screen off / on"
seed 1; adb shell am start -W -n $P/.MainActivity; sleep 6; adb shell input keyevent HOME; svc
adb shell input keyevent SLEEP; sleep 5; svc; adb shell input keyevent WAKEUP; sleep 5; svc
echo "=== 5 screen off long enough, then on: refresh at once"
seed 1; adb shell am start -W -n $P/.MainActivity; sleep 3; adb shell input keyevent HOME; adb shell input keyevent SLEEP; sleep 2
prefs; adb shell input keyevent WAKEUP; sleep 8; prefs
echo "=== 6 app updated while closed"; adb shell am force-stop $P; svc; echo stopped
adb install -r app/build/outputs/apk/debug/app-debug.apk; sleep 10; svc
echo "=== crashes"; adb logcat -d | grep -E "FATAL|AndroidRuntime|ForegroundService" | tail -40
exit 0
