# 雙屏桌面（DualDash）v0.6

方易通 UIS7870／Android 13 車機用的桌面。上方左右兩屏各放一個真正的 App，下方是自訂功能列。
不需要 root，也不含第三方函式庫。**尚未在實機測試，請停車後再安裝與測試。**

## 1. 編譯 APK（用 GitHub，電腦不用裝任何東西）

1. 在 GitHub 建立一個私人 repository。
2. 解壓縮後，把資料夾**裡面**的所有檔案拖進網頁上傳，要包含 `.github` 資料夾。
3. 到 **Actions**，等「編譯 APK」出現綠色勾勾。
4. 點進去，下載最下方的 `DualDash-theme`（主題版）或 `DualDash-std`（一般版），解壓縮後就是 APK。

也可以用 Android Studio 直接開啟專案編譯。

## 2. 安裝到車機

1. 用隨身碟把 APK 裝進車機。
2. 開啟開發人員選項：在「關於」連點版本號。有教學寫的密碼是 7870，各家韌體可能不同。
3. 開啟「**啟用任意形式視窗**」和「**強制將活動設為可調整大小**」，然後**重新開機**。
   找不到選項時，可改用 ADB：

       adb shell settings put global enable_freeform_support 1
       adb shell settings put global force_resizable_activities 1
       adb reboot

4. 打開「雙屏桌面」→ 中間的設定鈕 → 設為預設桌面。沒設為預設時，碰功能列可能會讓桌面蓋住 App。
   系統不讓你選時，可改用 ADB：

       adb shell cmd package set-home-activity com.android.launcher88/.Launcher   # 主題版
       adb shell cmd package set-home-activity tw.dualdash.launcher/.Launcher     # 一般版

### 主題版

套件名是 `com.android.launcher88`，比照方易通主題的命名，讓「工廠設定 → 主屏幕應用選擇」有機會列出它。
清單由各家韌體決定，不保證會出現；沒出現時仍可照上面的方法設為預設桌面。功能和一般版完全相同，兩個只要裝一個。

## 3. 使用

- 點每屏上方的圖示：直接在那一屏換 App。點「＋」新增，長按移除，每屏最多 5 個。
- 點功能列的「＋」：從已安裝的 App 清單挑選，並決定開在左屏或右屏。最多 6 個。
- 長按功能列上的 App：該格變成紅色「移除」，再點一次就移除；4 秒沒點會自動取消。不會解除安裝 App。
- 點功能列上的 App：開在指定的那一屏；再點一次回到該屏的預設 App。
- 長按音效：改用其他音效 App。
- 功能列最左邊的「主畫面」：顯示所有 App，點一個就全螢幕開啟；按「返回雙屏」或 Home 鍵回來。
- 每屏右上角的全螢幕鈕：把該屏的 App 放大到整個畫面，按 Home 鍵回到雙屏。
- 中間三個按鈕：左右對調、切換比例（5:5、6:4、7:3、3:7、4:6，長按回到 5:5）、設定。
- 按 Home 鍵：重新排好兩屏。

## 4. 還原

- 設定 →「開啟其他桌面」可回到原廠桌面，再到系統設定改回預設。
- 或直接解除安裝：`adb uninstall com.android.launcher88`（主題版）、`adb uninstall tw.dualdash.launcher`（一般版）
- **不要停用或移除原廠桌面。**

## 5. 實測清單

- [ ] 兩屏同時顯示，而且都能觸控
- [ ] 切換比例、左右對調後，視窗大小正確
- [ ] 倒車影像會蓋過桌面，退檔後恢復正常（最優先）
- [ ] 來電畫面、方向盤按鍵、360 環景正常
- [ ] 音量滑桿真的會改變喇叭音量
- [ ] 亮度滑桿真的會改變螢幕亮度
- [ ] 音效鈕能開啟內建調整器
- [ ] 熄火再發動後，兩屏會自動恢復

音量走方易通的系統服務 `com.syu.ms`；代碼參考自開源專案 FytRadio、Dashphonic、open-fyt-launcher 的公開資訊，程式為重新撰寫。

`app/test.keystore` 是公開的測試金鑰，只用來讓每次編譯的 APK 能互相覆蓋更新，不要拿來發布到商店。
