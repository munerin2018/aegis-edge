package com.beemdevelopment.aegis.receivers;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.UserManager;

import com.beemdevelopment.aegis.services.FloatingCodesService;

public class FloatingCodesBootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (action == null) return;
        if (!action.equals(Intent.ACTION_BOOT_COMPLETED)
                && !action.equals(Intent.ACTION_USER_UNLOCKED)) {
            return;
        }

        // ロックされたユーザーの資格情報ストレージには設定が読めない。USER_UNLOCKED で再試行する。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            UserManager um = (UserManager) context.getSystemService(Context.USER_SERVICE);
            if (um == null || !um.isUserUnlocked()) return;
        }

        FloatingCodesService.restoreIfNeeded(context);
    }
}
