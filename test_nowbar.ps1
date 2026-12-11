param(
    [switch]$Clean
)

$adb = "D:\Download\x\ScrcpyGUI\scrcpy-bin\adb.exe"
$outDir = "C:\Users\Administrator\.gemini\antigravity\brain\b9179b84-d6d9-45f9-8698-6c0641480c88\scratch"

if ($Clean) {
    & $adb shell "am broadcast -a com.sweet.nowbar.ACTION_LIVE_APP_UPDATE --ez active false --es notif_key test_wa"
    & $adb shell "am broadcast -a com.sweet.nowbar.ACTION_LIVE_APP_UPDATE --ez active false --es notif_key test_tg"
    & $adb shell "am broadcast -a com.sweet.nowbar.ACTION_LIVE_APP_UPDATE --ez active false --es notif_key test_uber"
    & $adb shell "am broadcast -a com.sweet.nowbar.ACTION_MEDIA_UPDATE --ez active false"
    Write-Output "Cleaned test notifications."
    exit 0
}

# 1. Send 3 distinct LiveApp notifications + 1 Media card
& $adb shell "am broadcast -a com.sweet.nowbar.ACTION_LIVE_APP_UPDATE --ez active true --es notif_key test_wa --es package_name com.whatsapp --es app_name WhatsApp --es title 'Ahmed' --es text 'ازيك يا بطل، فاضي النهاردة؟' --ez has_reply true"
& $adb shell "am broadcast -a com.sweet.nowbar.ACTION_LIVE_APP_UPDATE --ez active true --es notif_key test_tg --es package_name org.telegram.messenger.web --es app_name Telegram --es title 'Dev Group' --es text 'تم رفع التحديث الجديد بنجاح!' --ez has_reply true"
& $adb shell "am broadcast -a com.sweet.nowbar.ACTION_LIVE_APP_UPDATE --ez active true --es notif_key test_uber --es package_name com.ubercab --es app_name Uber --es title 'السائق في الطريق' --es text 'يصل خلال 4 دقائق · Toyota Corolla' --ei progress 65 --ei progress_max 100 --ez has_reply false"
& $adb shell "am broadcast -a com.sweet.nowbar.ACTION_MEDIA_UPDATE --ez active true --es title 'Starboy' --es artist 'The Weeknd' --ez is_playing true --es package_name com.spotify.music"

# 2. Lock & wake screen, capture compact pill, tap to expand, swipe to flip
& $adb shell "input keyevent 26; sleep 1; input keyevent 224; sleep 2; screencap -p /sdcard/nb_test1.png; input tap 540 2310; sleep 1; screencap -p /sdcard/nb_test2.png; input swipe 720 2200 320 2200 220; sleep 1; screencap -p /sdcard/nb_test3.png"

& $adb pull /sdcard/nb_test1.png "$outDir\nb_test1.png"
& $adb pull /sdcard/nb_test2.png "$outDir\nb_test2.png"
& $adb pull /sdcard/nb_test3.png "$outDir\nb_test3.png"
& $adb shell "rm /sdcard/nb_test1.png /sdcard/nb_test2.png /sdcard/nb_test3.png"
Write-Output "Test complete! Screenshots saved in $outDir"
