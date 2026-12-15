package com.beemdevelopment.aegis.services;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.beemdevelopment.aegis.R;
import com.beemdevelopment.aegis.ui.FloatingCodesActivity;

import java.util.Collections;

public class FloatingCodesService extends Service {
    private static final String CHANNEL = "floating_codes";
    public static final String ACTION_STATE_CHANGED = "com.beemdevelopment.aegis.FLOATING_STATE_CHANGED";
    /** 有効/無効フラグと位置を保存するファイル。再起動後も保持される。 */
    public static final String PREFS = "floating_shortcut_position";
    /** ユーザーが明示的に停止するまで true。起動時にサービスを復元する判断に使う。 */
    public static final String KEY_ENABLED = "enabled";
    /** 画面端アイコンのスライド表示・収納にかかる時間(ms)。 */
    private static final long SLIDE_ANIMATION_MS = 260;
    private static volatile boolean running;
    private WindowManager windows;
    private FrameLayout shortcut;
    private ImageView icon;
    private View edgeBar;
    private WindowManager.LayoutParams shortcutParams;
    private ValueAnimator slideAnimator;
    private int iconSize;
    private int visibleWidth;
    private int hiddenWidth;
    private int touchHeight;
    private int verticalMargin;
    private boolean expanded;
    private boolean hidden;
    private boolean onLeft;
    private boolean dragging;
    private float touchStartX;
    private float touchStartY;
    private long movementStartTime;
    private long touchDownTime;
    private int dragStartX;
    private int dragStartY;
    private boolean swiped;
    private SharedPreferences positionPrefs;
    private TextView removeTarget;

    public static boolean isRunning() { return running; }

    /**
     * 保存された有効フラグを見て、画面端バーを静かに復元する。
     * 再起動後・アプリ起動後の両方から呼ばれる。展開したアイコンを勝手に
     * スライド表示することはせず、細いバーとして表示する（サービス開始時はアニメーションなし）。
     * オーバーレイ描画権限がない、またはユーザーがまだロックされている場合は何もしない。
     */
    /** ロック解除前でも読めるデバイス保護ストレージの設定を返す。 */
    public static SharedPreferences getDeviceProtectedPrefs(Context context) {
        Context deContext = context;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            Context created = context.createDeviceProtectedStorageContext();
            if (created != null) {
                deContext = created;
            }
        }
        // 既存の資格情報ストレージ設定があれば移行する（初回のみ）。
        SharedPreferences cePrefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        SharedPreferences dePrefs = deContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!dePrefs.contains(KEY_ENABLED) && cePrefs.contains(KEY_ENABLED)) {
            dePrefs.edit()
                    .putBoolean(KEY_ENABLED, cePrefs.getBoolean(KEY_ENABLED, false))
                    .putBoolean("left", cePrefs.getBoolean("left", false))
                    .putInt("top", cePrefs.getInt("top", 0))
                    .putBoolean("hidden", cePrefs.getBoolean("hidden", false))
                    .commit();
        }
        return dePrefs;
    }

    public static void restoreIfNeeded(Context context) {
        if (!Settings.canDrawOverlays(context)) return;
        SharedPreferences prefs = getDeviceProtectedPrefs(context);
        if (!prefs.getBoolean(KEY_ENABLED, false)) return;
        try {
            ContextCompat.startForegroundService(context, new Intent(context, FloatingCodesService.class));
        } catch (RuntimeException e) {
            // 起動できない状態(ロック中・背景制限)なら次の USER_UNLOCKED / アプリ起動で再試行する
            Log.w("FloatingCodes", "Restore start failed, will retry on unlock/app launch", e);
        }
    }

    private void setRunning(boolean active) {
        running = active;
        if (active && positionPrefs != null) {
            // commit() で同期保存し、直後のシャットダウンでも有効フラグを残す。
            positionPrefs.edit().putBoolean(KEY_ENABLED, true).commit();
        }
        sendBroadcast(new Intent(ACTION_STATE_CHANGED).setPackage(getPackageName()));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!Settings.canDrawOverlays(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        positionPrefs = getDeviceProtectedPrefs(this);
        // システムによる再起動では、有効フラグが残っている場合にのみ静かに復元する。
        // 明示的に停止した場合はフラグが false になり、自動では出さない。
        if (intent == null && !positionPrefs.getBoolean(KEY_ENABLED, false)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        // 有効フラグを即時に保存する（シャットダウン直後でも復元条件を残す）。
        positionPrefs.edit().putBoolean(KEY_ENABLED, true).commit();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel(CHANNEL, getString(R.string.floating_title), NotificationManager.IMPORTANCE_LOW));
        }
        Intent open = new Intent(this, FloatingCodesActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pending = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        startForeground(8172, new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_aegis_quicksettings)
                .setContentTitle(getString(R.string.floating_notification))
                .setContentIntent(pending).setOngoing(true).build());
        if (shortcut == null) {
            windows = (WindowManager) getSystemService(WINDOW_SERVICE);
            positionPrefs = getDeviceProtectedPrefs(this);
            onLeft = positionPrefs.getBoolean("left", false);
            // 起動時は収納状態(hidden)を引き継がず、通常のバーとして見える状態に戻す。
            // 収納状態を保存したまま復元すると、シャットダウン後に細い縁しか見えなくなる。
            hidden = false;
            positionPrefs.edit().putBoolean("hidden", false).apply();
            float density = getResources().getDisplayMetrics().density;
            shortcut = new FrameLayout(this);
            shortcut.setClipChildren(true);
            shortcut.setContentDescription(getString(R.string.floating_open));
            shortcut.setClickable(true);
            icon = new ImageView(this);
            icon.setImageDrawable(getApplicationInfo().loadIcon(getPackageManager()));
            icon.setAlpha(0.85f);
            iconSize = (int) (48 * density);
            visibleWidth = (int) (40 * density);
            hiddenWidth = Math.max(1, (int) (10 * density));
            verticalMargin = (int) (16 * density);
            touchHeight = iconSize + 2 * verticalMargin;
            shortcut.addView(icon, new FrameLayout.LayoutParams(iconSize, iconSize,
                    (onLeft ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL));
            edgeBar = new View(this);
            GradientDrawable barBackground = new GradientDrawable();
            barBackground.setColor(0xc82ad7e8);
            barBackground.setCornerRadius(4 * density);
            edgeBar.setBackground(barBackground);
            shortcut.addView(edgeBar, new FrameLayout.LayoutParams(hiddenWidth, iconSize,
                    (onLeft ? Gravity.LEFT : Gravity.RIGHT) | Gravity.CENTER_VERTICAL));
            int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE;
            // FLAG_SECURE を付けるとスクリーンショットで端の領域が黒くなるため付けない。
            // 認証コード一覧画面自体は FloatingCodesActivity 側で保護されている。
            shortcutParams = new WindowManager.LayoutParams(visibleWidth, touchHeight, type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                    PixelFormat.TRANSLUCENT);
            shortcutParams.gravity = (onLeft ? Gravity.LEFT : Gravity.RIGHT) | Gravity.TOP;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                shortcutParams.setFitInsetsSides(WindowInsets.Side.TOP | WindowInsets.Side.BOTTOM);
            }
            shortcutParams.y = clampY(positionPrefs.getInt("top", (int) (120 * density)) - verticalMargin);
            updateHiddenAppearance();
            updateIconOffset(visibleWidth);
            shortcut.setOnClickListener(v -> {
                // タップでは展開しない（内側スワイプでのみ展開する）。
                // 展開中にタップしたときだけ認証コード一覧を開く。
                if (expanded) {
                    setExpanded(false);
                    startActivity(open);
                }
            });
            shortcut.setOnTouchListener((v, event) -> {
                if (event.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
                    if (expanded && !dragging) setExpanded(false);
                    return false;
                } else if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    touchStartX = event.getRawX();
                    touchStartY = event.getRawY();
                    movementStartTime = 0;
                    touchDownTime = SystemClock.uptimeMillis();
                    swiped = false;
                    dragging = false;
                } else if (event.getActionMasked() == MotionEvent.ACTION_MOVE && dragging) {
                    shortcutParams.x = clampX(dragStartX + Math.round(event.getRawX() - touchStartX));
                    shortcutParams.y = clampY(dragStartY + Math.round(event.getRawY() - touchStartY));
                    windows.updateViewLayout(shortcut, shortcutParams);
                    updateRemoveTarget(isOverRemoveTarget(event));
                    return true;
                } else if (event.getActionMasked() == MotionEvent.ACTION_UP && dragging) {
                    if (isOverRemoveTarget(event)) {
                        dragging = false;
                        hideRemoveTarget();
                        // ユーザーの明示的な停止: 再起動後に自動起動しない
                        positionPrefs.edit().putBoolean(KEY_ENABLED, false).commit();
                        stopSelf();
                    } else {
                        finishDrag();
                    }
                    return true;
                } else if (event.getActionMasked() == MotionEvent.ACTION_CANCEL && dragging) {
                    finishDrag();
                    return true;
                } else if ((event.getActionMasked() == MotionEvent.ACTION_MOVE
                        || event.getActionMasked() == MotionEvent.ACTION_UP) && !swiped) {
                    float delta = event.getRawX() - touchStartX;
                    float deltaY = event.getRawY() - touchStartY;
                    if (movementStartTime == 0
                            && Math.max(Math.abs(delta), Math.abs(deltaY)) >= density) {
                        movementStartTime = SystemClock.uptimeMillis();
                    }
                    boolean moved = Math.max(Math.abs(delta), Math.abs(deltaY)) >= 6 * density;
                    // 横移動が主方向なら展開/収納を優先し、縦移動が主方向のときだけドラッグする。
                    // 150ms経過だけでドラッグ側へ倒すと、ゆっくりした内側スワイプが効かなくなるため外す。
                    boolean moveShortcut = event.getActionMasked() == MotionEvent.ACTION_MOVE && moved
                            && Math.abs(deltaY) > Math.abs(delta);
                    if (moveShortcut) {
                        v.setPressed(false);
                        v.cancelLongPress();
                        startDrag();
                        shortcutParams.x = clampX(dragStartX + Math.round(delta));
                        shortcutParams.y = clampY(dragStartY + Math.round(deltaY));
                        windows.updateViewLayout(shortcut, shortcutParams);
                        updateRemoveTarget(isOverRemoveTarget(event));
                        return true;
                    }
                    // 触れただけでは反応しないよう、横24dp以上の移動があり、
                    // かつ横移動が主方向のときだけスワイプとして扱う。
                    if (Math.abs(delta) >= 24 * density && Math.abs(delta) >= Math.abs(deltaY) * 2) {
                        swiped = true;
                        v.setPressed(false);
                        v.cancelLongPress();
                        boolean inward = onLeft ? delta > 0 : delta < 0;
                        if (inward) {
                            if (hidden) setHidden(false);
                            setExpanded(true);
                        } else {
                            setHidden(true);
                        }
                        return true;
                    }
                } else if (event.getActionMasked() == MotionEvent.ACTION_UP && swiped) {
                    return true;
                }
                return swiped;
            });
            try {
                windows.addView(shortcut, shortcutParams);
                // 起動直後はスライドさせず、幅を直接セットして静かに出す。
                expanded = false;
                shortcutParams.width = visibleWidth;
                updateIconOffset(visibleWidth);
                applyExpandedState();
                setRunning(true);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    shortcut.post(() -> shortcut.setSystemGestureExclusionRects(Collections.singletonList(
                            new Rect(0, 0, shortcut.getWidth(), shortcut.getHeight()))));
                }
            } catch (RuntimeException e) {
                // 権限不足などでウィンドウを追加できない場合は、理由を残してサービスを止める。
                // メニュー表示は ACTION_STATE_CHANGED の受信側で実状態に同期される。
                Log.e("FloatingCodes", "Failed to add floating shortcut window", e);
                shortcut = null;
                sendBroadcast(new Intent(ACTION_STATE_CHANGED).setPackage(getPackageName()));
                stopSelf();
            }
        }
        // プロセスが終了されても、有効フラグに基づいて静かに復元される（展開はしない）。
        return START_STICKY;
    }

    private void startDrag() {
        if (shortcut == null || shortcutParams == null) return;
        dragging = true;
        swiped = true;
        if (hidden) setHidden(false);
        if (slideAnimator != null) slideAnimator.cancel();
        int[] location = new int[2];
        shortcut.getLocationOnScreen(location);
        dragStartX = clampX(location[0]);
        dragStartY = shortcutParams.y;
        expanded = true;
        updateHiddenAppearance();
        icon.setAlpha(1f);
        shortcutParams.width = iconSize;
        shortcutParams.gravity = Gravity.LEFT | Gravity.TOP;
        shortcutParams.x = dragStartX;
        setIconGravity(false);
        updateIconOffset(iconSize);
        windows.updateViewLayout(shortcut, shortcutParams);
        showRemoveTarget();
    }

    private void finishDrag() {
        dragging = false;
        hideRemoveTarget();
        onLeft = shortcutParams.x + iconSize / 2 < screenSize().widthPixels / 2;
        shortcutParams.gravity = (onLeft ? Gravity.LEFT : Gravity.RIGHT) | Gravity.TOP;
        shortcutParams.x = 0;
        shortcutParams.y = clampY(shortcutParams.y);
        setIconGravity(onLeft);
        windows.updateViewLayout(shortcut, shortcutParams);
        positionPrefs.edit().putBoolean("left", onLeft).putInt("top", shortcutParams.y + verticalMargin).apply();
        setExpanded(false);
    }

    private void setIconGravity(boolean leftEdge) {
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) icon.getLayoutParams();
        params.gravity = (leftEdge ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL;
        icon.setLayoutParams(params);
    }

    private DisplayMetrics screenSize() {
        DisplayMetrics metrics = new DisplayMetrics();
        windows.getDefaultDisplay().getMetrics(metrics);
        return metrics;
    }

    private int clampX(int x) {
        return Math.max(0, Math.min(x, Math.max(0, screenSize().widthPixels - iconSize)));
    }

    private int clampY(int y) {
        return Math.max(0, Math.min(y, Math.max(0, screenSize().heightPixels - touchHeight)));
    }

    private void setExpanded(boolean show) {
        if (shortcut == null || shortcutParams == null) return;
        expanded = show;
        // アイコンとバーを同時に表示し、スライドアニメーション中にクロスフェードさせる。
        // アイコンを即座に消すと「ピッ」と切り替わって見えるため、表示・非表示はアニメーション終了後に確定する。
        icon.setVisibility(View.VISIBLE);
        edgeBar.setVisibility(View.VISIBLE);
        updateEdgeBarWidth();
        icon.setAlpha(show ? 1f : 0.85f);
        if (slideAnimator != null) slideAnimator.cancel();
        slideAnimator = ValueAnimator.ofInt(shortcutParams.width, show ? iconSize : visibleWidth);
        slideAnimator.setDuration(SLIDE_ANIMATION_MS);
        slideAnimator.setInterpolator(new DecelerateInterpolator());
        slideAnimator.addUpdateListener(animation -> {
            shortcutParams.width = (int) animation.getAnimatedValue();
            float fraction = animation.getAnimatedFraction();
            float target = show ? 1f : 0f;
            if (show) {
                icon.setAlpha(0.85f + (target - 0.85f) * fraction);
                edgeBar.setAlpha(1f - fraction);
            } else {
                icon.setAlpha(0.85f);
                edgeBar.setAlpha(fraction);
            }
            updateIconOffset(shortcutParams.width);
            windows.updateViewLayout(shortcut, shortcutParams);
        });
        slideAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                applyExpandedState();
            }
        });
        slideAnimator.start();
    }

    private void applyExpandedState() {
        if (shortcut == null) return;
        icon.setVisibility(expanded && !hidden ? View.VISIBLE : View.INVISIBLE);
        edgeBar.setVisibility(expanded && !hidden ? View.INVISIBLE : View.VISIBLE);
        edgeBar.setAlpha(1f);
        updateEdgeBarWidth();
    }

    private void updateEdgeBarWidth() {
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) edgeBar.getLayoutParams();
        params.width = hidden ? Math.max(1, hiddenWidth / 2) : hiddenWidth;
        params.gravity = (onLeft ? Gravity.LEFT : Gravity.RIGHT) | Gravity.CENTER_VERTICAL;
        edgeBar.setLayoutParams(params);
    }

    private void updateIconOffset(int width) {
        int offset = Math.max(0, (iconSize - width) * 2);
        icon.setTranslationX(onLeft ? -offset : offset);
    }

    private void setHidden(boolean value) {
        hidden = value;
        positionPrefs.edit().putBoolean("hidden", value).apply();
        if (value) {
            setExpanded(false);
        } else {
            applyExpandedState();
        }
    }

    private void updateHiddenAppearance() {
        applyExpandedState();
    }

    private void showRemoveTarget() {
        if (removeTarget != null) return;
        float density = getResources().getDisplayMetrics().density;
        removeTarget = new TextView(this);
        removeTarget.setText("×");
        removeTarget.setTextSize(36);
        removeTarget.setTextColor(0xffffffff);
        removeTarget.setGravity(Gravity.CENTER);
        removeTarget.setContentDescription(getString(R.string.floating_drop_to_stop));
        updateRemoveTarget(false);
        int size = (int) (72 * density);
        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE;
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(size, size, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        params.y = (int) (48 * density);
        params.alpha = 0.75f;
        try {
            windows.addView(removeTarget, params);
        } catch (RuntimeException e) {
            removeTarget = null;
        }
    }

    private void updateRemoveTarget(boolean selected) {
        if (removeTarget == null) return;
        GradientDrawable background = new GradientDrawable();
        background.setShape(GradientDrawable.OVAL);
        background.setColor(selected ? 0xffd32f2f : 0xff494d58);
        removeTarget.setBackground(background);
    }

    private boolean isOverRemoveTarget(MotionEvent event) {
        if (removeTarget == null || !removeTarget.isAttachedToWindow()) return false;
        int[] location = new int[2];
        removeTarget.getLocationOnScreen(location);
        return event.getRawX() >= location[0] && event.getRawX() <= location[0] + removeTarget.getWidth()
                && event.getRawY() >= location[1] && event.getRawY() <= location[1] + removeTarget.getHeight();
    }

    private void hideRemoveTarget() {
        if (removeTarget != null) {
            windows.removeView(removeTarget);
            removeTarget = null;
        }
    }

    @Override
    public void onDestroy() {
        if (slideAnimator != null) slideAnimator.cancel();
        hideRemoveTarget();
        if (shortcut != null) {
            windows.removeView(shortcut);
            shortcut = null;
        }
        // 有効フラグはここでは落とさない。明示的な停止時には呼び出し側で無効化済みであり、
        // プロセス終了時にフラグを維持することで、次回起動時に画面端ショートカットを復元できる。
        setRunning(false);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
