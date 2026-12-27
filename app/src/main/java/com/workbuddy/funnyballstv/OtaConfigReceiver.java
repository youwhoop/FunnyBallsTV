package com.workbuddy.funnyballstv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

/**
 * Allows configuring the OTA source from a TV box via ADB, e.g.:
 * adb shell am broadcast -n com.workbuddy.funnyballstv/.OtaConfigReceiver \
 *   --es url "https://api.github.com/repos/OWNER/REPO/releases/latest"
 */
public class OtaConfigReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !OtaUpdateManager.ACTION_SET_OTA_URL.equals(intent.getAction())) return;
        String url = intent.getStringExtra("url");
        new OtaUpdateManager(context).setOtaUrl(url);
        Toast.makeText(context, "OTA 地址已更新", Toast.LENGTH_LONG).show();
    }
}
