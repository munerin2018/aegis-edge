package com.beemdevelopment.aegis.receivers;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.beemdevelopment.aegis.services.FloatingCodesService;

public class FloatingCodesBootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (action == null) return;
        if (!action.equals(Intent.ACTION_BOOT_COMPLETED)
                && !action.equals(Intent.ACTION_USER_UNLOCKED)
                && !action.equals(Intent.ACTION_LOCKED_BOOT_COMPLETED)) {
            return;
        }

        // ロック解除前はデバイス保護ストレージの設定を読むため、ロック状態でも復元できる。
        // 復元できない場合は USER_UNLOCKED / アプリ起動で再試行される。

        FloatingCodesService.restoreIfNeeded(context);
    }
}
