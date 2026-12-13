package com.beemdevelopment.aegis.helpers;

import android.content.Context;

import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;

public class BiometricsHelper {
    private BiometricsHelper() {

    }

    public static BiometricManager getManager(Context context) {
        BiometricManager manager = BiometricManager.from(context);
        if (manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS) {
            return manager;
        }
        return null;
    }

    public static boolean isCanceled(int errorCode) {
        return errorCode == BiometricPrompt.ERROR_CANCELED
                || errorCode == BiometricPrompt.ERROR_USER_CANCELED
                || errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON;
    }

    public static boolean isAvailable(Context context) {
        return getManager(context) != null;
    }

    /**
     * 生体認証が使えるかどうかの理由を返す。
     * 指紋未登録（BIOMETRIC_ERROR_NONE_ENROLLED）の場合は、センサー自体は存在するものの
     * まだ登録されていない状態であり、再登録の案内が必要になる。
     */
    public static int getAvailability(Context context) {
        try {
            BiometricManager manager = BiometricManager.from(context);
            return manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG);
        } catch (Exception e) {
            return BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE;
        }
    }

    /** 指紋・顔などの生体情報が端末に登録されていない状態か。 */
    public static boolean isNoBiometricsEnrolled(Context context) {
        return getAvailability(context) == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED;
    }
}
