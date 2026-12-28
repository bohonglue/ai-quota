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
if [ "$1" = 34 ]; then
echo "=== A background, screen on"; sleep 35; prefs | grep google; sleep 140; prefs | grep google
else
echo "=== B screen off then on"; adb shell input keyevent SLEEP; sleep 175; prefs | grep google; adb shell input keyevent WAKEUP; sleep 8; prefs | grep google
fi
echo "=== C app updated while running"; svc; adb install -r app/build/outputs/apk/debug/app-debug.apk; sleep 10; svc
echo "=== D reboot"; adb reboot; sleep 10; adb wait-for-device; timeout 200 adb shell 'while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 1; done'; sleep 5; adb shell input keyevent 82; sleep 40; svc
echo "=== crashes"; adb logcat -d | grep -E "FATAL|mAllowStartForeground false|aiquota.*Exception" | tail -20
exit 0
