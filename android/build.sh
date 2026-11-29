set -e
cd "$(dirname "$0")"; mkdir -p assets; cp ../index.html assets/index.html
BT=/opt/android/build-tools/34.0.0; PJ=/opt/android/platforms/android-34/android.jar
rm -rf build && mkdir -p build/res build/classes build/dex
$BT/aapt2 compile --dir res -o build/res/res.zip
$BT/aapt2 link -o build/base.apk -I $PJ --manifest AndroidManifest.xml -A assets --java build/gen build/res/res.zip
javac -g:none -nowarn -source 8 -target 8 -bootclasspath $PJ -classpath $PJ -d build/classes $(find src build/gen -name '*.java') 2>&1 | grep -vE "Picked|warning|^Note" || true
java -cp /tmp/r8.jar com.android.tools.r8.D8 --min-api 24 --lib $PJ --output build/dex $(find build/classes -name '*.class') 2>&1 | grep -v Picked || true
cd build && cp base.apk unsigned.apk && zip -qj unsigned.apk dex/classes.dex && $BT/zipalign -f -p 4 unsigned.apk aligned.apk && cd ..
rm -f UnforgettableExperiences.apk
$BT/apksigner sign --ks ue.keystore --ks-pass env:UE_KS_PASS --out UnforgettableExperiences.apk build/aligned.apk 2>&1 | grep -v Picked || true
$BT/apksigner verify UnforgettableExperiences.apk 2>&1 | grep -v Picked && echo VERIFIED
$BT/aapt2 dump badging UnforgettableExperiences.apk | grep -E "^package|application-label:"
ls -la UnforgettableExperiences.apk
