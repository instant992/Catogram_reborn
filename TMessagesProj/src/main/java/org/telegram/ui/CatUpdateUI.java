package org.telegram.ui;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import androidx.core.app.NotificationCompat;
import java.lang.ref.WeakReference;
import java.util.WeakHashMap;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.DialogsActivityTopPanelLayout;
import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;
import static org.telegram.ui.CatUpdates.*;
import static org.telegram.ui.CatUpdates.Phase.*;

final class CatUpdateUI {
    static final String ACTION = "wtf.foxigram.app.SHOW_UPDATE";
    private static final String CHANNEL = "catogram_updates";
    private static final int ID = 746601;
    private static final WeakHashMap<Card,Boolean> cards = new WeakHashMap<>();
    private static WeakReference<AlertDialog> dialog = new WeakReference<>(null);
    private static boolean installerFailed;
    private static int hidden;
    private static Phase lastNotified;
    private static long lastTime;
    private static int percent() { return size == 0 ? 0 : (int)(received*100/size); }

    private static String title() {
        switch (phase) {
            case CHECKING: return getString(R.string.CatChecking);
            case CURRENT: return getString(R.string.CatCurrent);
            case DOWNLOADING: return getString(R.string.CatOtaLoading)+"  "+percent()+"%";
            case VERIFYING: return getString(R.string.CatOtaVerify);
            case READY: return getString(R.string.CatOtaReady);
            case FAILED: return getString(R.string.CatOtaFailed);
            default: return getString(R.string.CatUpdateTitle);
        }
    }

    private static String detail() {
        if (phase == FAILED) return failure;
        if (phase == CURRENT || phase == CHECKING) return "Catogram";
        if (phase == DOWNLOADING) return AndroidUtilities.formatFileSize(received)+" / "+AndroidUtilities.formatFileSize(size);
        if (phase == READY && installerFailed) return getString(R.string.CatOtaInstaller);
        if (phase == READY && !allowed()) return getString(R.string.CatOtaPermission);
        return version+"  ·  "+AndroidUtilities.formatFileSize(size);
    }

    static void refresh(boolean notify) {
        if (phase != READY) installerFailed = false;
        for (Card card : new java.util.ArrayList<>(cards.keySet())) if (card != null) card.render();
        if (notify) notification();
    }

    static void installError() {
        installerFailed = true;
        refresh(true);
    }

    static boolean showing() {
        AlertDialog d = dialog.get();
        return d != null && d.isShowing();
    }

    static void show(BaseFragment p) {
        if (showing() || p.getParentActivity() == null || p.isPaused()) return;
        Card card = new Card(p,null);
        AlertDialog d = new AlertDialog.Builder(p.getParentActivity()).setView(card).create();
        if (p.showDialog(d) != null) {
            dialog = new WeakReference<>(d);
            card.render();
            if (code > 0) ctx().getSharedPreferences("cat_updates",0).edit().putInt("shown",code).apply();
        }
    }

    static void attach(BaseFragment p, DialogsActivityTopPanelLayout panel) {
        Card card = new Card(p,panel);
        panel.addView(card);
        card.render();
    }

    private static class Card extends LinearLayout {
        final BaseFragment parent;
        final DialogsActivityTopPanelLayout panel;
        final TextView heading, info, primary, secondary, close, note;
        final ProgressBar bar;
        final int accent = Theme.getColor(Theme.key_featuredStickers_addButton);
        final boolean compact;

        TextView label(int sp, int color, boolean bold) {
            TextView v = new TextView(getContext());
            v.setTextSize(sp);
            v.setTextColor(Theme.getColor(color));
            if (bold) v.setTypeface(android.graphics.Typeface.create("sans-serif-medium",0));
            v.setGravity(compact ? Gravity.START : Gravity.CENTER);
            return v;
        }

        Card(BaseFragment p, DialogsActivityTopPanelLayout container) {
            super(container == null ? p.getParentActivity() : container.getContext());
            parent = p;
            panel = container;
            compact = panel != null;
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER_HORIZONTAL);
            int pad = dp(compact ? 12 : 22);
            setPadding(pad,dp(compact ? 9 : 18),pad,dp(compact ? 9 : 8));
            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(compact ? HORIZONTAL : VERTICAL);
            row.setGravity(Gravity.CENTER);
            addView(row,new LayoutParams(-1,-2));
            ImageView logo = new ImageView(getContext());
            logo.setImageResource(R.drawable.catogram_icon);
            logo.setOutlineProvider(new android.view.ViewOutlineProvider() {
                public void getOutline(View view, android.graphics.Outline o) {
                    o.setOval(0,0,view.getWidth(),view.getHeight());
                }
            });
            logo.setClipToOutline(true);
            int side = dp(compact ? 40 : 76);
            row.addView(logo, new LayoutParams(side,side));
            LinearLayout text = new LinearLayout(getContext());
            text.setOrientation(VERTICAL);
            text.setPadding(compact ? dp(12) : 0,compact ? 0 : dp(16),0,0);
            row.addView(text,compact ? new LayoutParams(0,-2,1) : new LayoutParams(-1,-2));
            heading = label(compact?15:21,compact?Theme.key_windowBackgroundWhiteBlackText:Theme.key_dialogTextBlack,true);
            info = label(compact?13:15,compact?Theme.key_windowBackgroundWhiteGrayText:Theme.key_dialogTextGray,false);
            info.setPadding(0,dp(compact?2:6),0,0);
            text.addView(heading);
            text.addView(info);
            close = label(23,Theme.key_windowBackgroundWhiteGrayText,false);
            close.setGravity(Gravity.CENTER);
            if (compact) {
                row.addView(close,new LayoutParams(dp(42),dp(42)));
                setBackground(Theme.getSelectorDrawable(false));
                setOnClickListener(v -> CatUpdateUI.show(parent));
            }
            bar = new ProgressBar(getContext(),null,android.R.attr.progressBarStyleHorizontal);
            bar.setMax(100);
            bar.setProgressTintList(android.content.res.ColorStateList.valueOf(accent));
            bar.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(accent));
            LayoutParams bp = new LayoutParams(-1,dp(9));
            bp.topMargin = dp(compact?4:14);
            addView(bar,bp);
            primary = label(16,Theme.key_featuredStickers_buttonText,true);
            secondary = label(15,Theme.key_dialogTextBlue,true);
            note = label(13,Theme.key_dialogTextBlue,false);
            if (!compact) {
                primary.setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(14),accent,
                        Theme.getColor(Theme.key_featuredStickers_addButtonPressed)));
                LayoutParams lp = new LayoutParams(-1,dp(50));
                lp.topMargin = dp(18);
                addView(primary,lp);
                addView(secondary,new LayoutParams(-1,dp(48)));
                note.setText(getString(R.string.CatOtaNotify));
                note.setPadding(0,dp(6),0,dp(12));
                addView(note);
                note.setOnClickListener(v -> {
                    try {
                        getContext().startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                android.net.Uri.parse("package:"+ctx().getPackageName())));
                    } catch (Exception ignored) {}
                });
                primary.setOnClickListener(v -> {
                    if (phase == READY) install(parent);
                    else if (phase == DOWNLOADING) CatUpdates.cancel();
                    else if (phase == FAILED && code == 0) check(parent,true);
                    else if (phase == AVAILABLE || phase == FAILED) download();
                });
                secondary.setOnClickListener(v -> {
                    AlertDialog d = dialog.get();
                    if (d != null) d.dismiss();
                });
            }
            cards.put(this,true);
        }

        void render() {
            if (compact) {
                panel.setViewVisible(this,visible() && (code != hidden || phase != AVAILABLE));
                if (!visible()) return;
                close.setText(phase == AVAILABLE ? "×" : "›");
                close.setContentDescription(getString(phase == AVAILABLE ? R.string.Close : R.string.CatUpdateTitle));
                close.setOnClickListener(v -> {
                    if (phase == AVAILABLE) { hidden=code; render(); }
                    else CatUpdateUI.show(parent);
                });
            }
            heading.setText(title());
            info.setText(detail());
            boolean loading = phase == DOWNLOADING;
            boolean spinning = phase == CHECKING || phase == VERIFYING;
            bar.setVisibility(loading || spinning ? VISIBLE : GONE);
            bar.setIndeterminate(spinning);
            if (loading) bar.setProgress(percent());
            if (compact) return;
            primary.setVisibility(spinning || phase == CURRENT || phase == IDLE ? GONE : VISIBLE);
            primary.setText(getString(loading ? R.string.Cancel : phase == FAILED ? R.string.Retry :
                    phase == READY ? (allowed()?R.string.CatInstallFile:R.string.CatOtaAllow) : R.string.AppUpdateDownloadNow));
            secondary.setText(getString(loading || spinning ? R.string.Hide : R.string.Close));
            note.setVisibility(manager().areNotificationsEnabled() ? GONE : VISIBLE);
        }
    }

    private static NotificationManager manager() {
        return (NotificationManager)ctx().getSystemService(Context.NOTIFICATION_SERVICE);
    }

    static void clearNotification() {
        try { manager().cancel(ID); } catch (Exception ignored) {}
    }

    private static void notification() {
        if (!visible()) { clearNotification(); return; }
        long now = android.os.SystemClock.elapsedRealtime();
        if (phase == DOWNLOADING && lastNotified == phase && now-lastTime < 1000) return;
        lastNotified=phase;
        lastTime=now;
        try {
            NotificationManager m = manager();
            if (!m.areNotificationsEnabled()) return;
            if (Build.VERSION.SDK_INT >= 26 && m.getNotificationChannel(CHANNEL)==null)
                m.createNotificationChannel(new NotificationChannel(CHANNEL,getString(R.string.CatOtaChannel),
                        NotificationManager.IMPORTANCE_LOW));
            Intent intent = new Intent(ctx(),LaunchActivity.class).setAction(ACTION)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent tap = PendingIntent.getActivity(ctx(),ID,intent,
                    PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            boolean progress = phase == DOWNLOADING || phase == VERIFYING;
            NotificationCompat.Builder b = new NotificationCompat.Builder(ctx(),CHANNEL)
                    .setSmallIcon(R.drawable.notification).setColor(0xff4789e8)
                    .setContentTitle(title()).setContentText(detail()).setContentIntent(tap)
                    .setOnlyAlertOnce(true).setShowWhen(false).setOngoing(progress).setAutoCancel(!progress);
            if (progress) b.setProgress(100,percent(),phase==VERIFYING);
            m.notify(ID,b.build());
        } catch (Exception e) { org.telegram.messenger.FileLog.e(e); }
    }
}
