package me.jhot.meld;

import me.jhot.meld.service.SettingChange;

interface IShizukuService {
    void grantSecureSettings(String packageName) = 1;
    void putSettings(in List<SettingChange> settings) = 2;
    void setMediaVolumeDirect(int volume) = 3;
    List<String> suspendPackages(in List<String> packages) = 4;
    List<String> unsuspendPackages(in List<String> packages) = 5;
    boolean resetSoundDose() = 6;
    void setWiredMediaVolumeDirect(int volume) = 7;
    // Shizuku calls this fixed code to stop the service; AIDL then requires ids on every method.
    void destroy() = 16777114;
}
