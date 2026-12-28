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
T(){ adb shell svc wifi enable; seed 0; adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 5; adb shell input keyevent HOME; }
T
W(){ adb shell dumpsys power | grep -m1 mWakefulness=; prefs | grep google; }
echo "=== B"; sleep 5; adb shell input keyevent SLEEP; sleep 3; W; for i in 1 2 3 4; do sleep 45; W; done
echo WAKE; adb shell input keyevent WAKEUP; sleep 8; W
adb logcat -d | grep -iE "Going to sleep|Waking up|SCREEN_O|WM-WorkerWrapper|WM-.*RefreshWorker|FATAL" | tail -30
exit 0
