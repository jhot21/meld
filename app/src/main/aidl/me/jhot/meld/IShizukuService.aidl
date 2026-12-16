package me.jhot.meld;

import me.jhot.meld.service.SettingChange;

interface IShizukuService {
    void grantSecureSettings(String packageName);
    void putSettings(in List<SettingChange> settings);
    void setMediaVolumeDirect(int volume);
    List<String> suspendPackages(in List<String> packages);
    List<String> unsuspendPackages(in List<String> packages);
    boolean resetSoundDose();
    void destroy();
}
