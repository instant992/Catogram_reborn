package org.telegram.ui;

import android.app.Activity;
import android.content.Intent;
import android.graphics.*;
import android.text.*;
import android.widget.*;
import androidx.core.content.FileProvider;
import org.telegram.messenger.*;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import java.io.*;
import java.util.Date;
import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

final class CatMessageCard {
    static void open(ChatActivity parent, MessageObject message, CharSequence source) {
        Activity ctx = parent.getParentActivity();
        if (ctx == null || TextUtils.isEmpty(source)) return;
        StringBuilder body = new StringBuilder(source.toString());
        if (message.messageOwner.entities != null) {
            for (var entity : message.messageOwner.entities) {
                if (entity instanceof org.telegram.tgnet.TLRPC.TL_messageEntitySpoiler) {
                    for (int i = Math.max(0,entity.offset); i < Math.min(body.length(),entity.offset + entity.length); i++) body.setCharAt(i, '█');
                }
            }
        }
        long id = message.getFromChatId();
        MessagesController controller = MessagesController.getInstance(message.currentAccount);
        var user = id > 0 ? controller.getUser(id) : null;
        var chat = id < 0 ? controller.getChat(-id) : null;
        String author = user != null ? ContactsController.formatName(user.first_name,user.last_name) : chat != null ? chat.title : "";
        String time = android.text.format.DateFormat.getTimeFormat(ctx).format(new Date(message.messageOwner.date * 1000L));
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), 0, dp(18), 0);
        ImageView preview = new ImageView(ctx);
        preview.setAdjustViewBounds(true);
        preview.setMaxHeight(dp(270));
        box.addView(preview, -1, -2);
        CheckBox name = toggle(box,R.string.CatAuthor);
        CheckBox clock = toggle(box,R.string.CatTime);
        CheckBox dark = toggle(box,R.string.CatDark);
        name.setEnabled(!TextUtils.isEmpty(author));
        Runnable refresh = () -> preview.setImageBitmap(draw(body.toString(),name.isChecked()?author:"",clock.isChecked()?time:"",dark.isChecked()));
        for (CheckBox check : new CheckBox[]{name,clock,dark}) check.setOnCheckedChangeListener((v,state) -> refresh.run());
        refresh.run();
        parent.showDialog(new AlertDialog.Builder(ctx).setTitle(getString(R.string.CatCard)).setView(box)
            .setNegativeButton(getString(R.string.Cancel),null)
            .setPositiveButton(getString(R.string.ShareFile),(d,w) -> {
                Bitmap bitmap = ((android.graphics.drawable.BitmapDrawable)preview.getDrawable()).getBitmap();
                Utilities.globalQueue.postRunnable(() -> {
                    try {
                        File dir = new File(ctx.getFilesDir(),"cache/cards");
                        dir.mkdirs();
                        File[] old = dir.listFiles();
                        if (old != null) for (File f:old) if (f.lastModified()<System.currentTimeMillis()-86400000L) f.delete();
                        File target = File.createTempFile("Catogram-", ".png",dir);
                        try (FileOutputStream stream = new FileOutputStream(target)) {
                            if (!bitmap.compress(Bitmap.CompressFormat.PNG,100,stream)) throw new IOException();
                        }
                        var uri = FileProvider.getUriForFile(ctx, ApplicationLoader.getApplicationId()+".provider",target);
                        AndroidUtilities.runOnUIThread(() -> {
                            if (ctx.isFinishing() || ctx.isDestroyed()) return;
                            Intent send = new Intent(Intent.ACTION_SEND).setType("image/png")
                                .putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            ctx.startActivity(Intent.createChooser(send,getString(R.string.ShareFile)));
                        });
                    } catch(Exception e) {
                        AndroidUtilities.runOnUIThread(() -> Toast.makeText(ctx,getString(R.string.ErrorOccurred),Toast.LENGTH_SHORT).show());
                    }
                });
            }).create());
    }
    private static CheckBox toggle(LinearLayout box,int res) {
        CheckBox check = new CheckBox(box.getContext());
        check.setText(getString(res));
        check.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        box.addView(check,-1,dp(44));
        return check;
    }
    private static Bitmap draw(String body,String name,String time,boolean dark) {
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(40);
        p.setColor(dark ? 0xfff1f5ff : 0xff172236);
        StaticLayout layout = StaticLayout.Builder.obtain(body,0,body.length(),p,872)
                .setMaxLines(28).setEllipsize(TextUtils.TruncateAt.END).setLineSpacing(6,1).build();
        int top = TextUtils.isEmpty(name) ? 106 : 168;
        int height = top + layout.getHeight() + 152;
        Bitmap image = Bitmap.createBitmap(1080,height,Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(image);
        TextPaint ink = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        ink.setShader(new LinearGradient(0,0,1080,height,dark?0xff152036:0xffa0e9dd,dark?0xff503e80:0xffacb9ff,Shader.TileMode.CLAMP));
        canvas.drawPaint(ink);
        ink.setShader(null);
        ink.setColor(dark?0xff202638:Color.WHITE);
        canvas.drawRoundRect(56,56,1024,height-56,48,48,ink);
        ink.setColor(dark?0xff9ecffa:0xff3561a6);
        ink.setTypeface(Typeface.DEFAULT_BOLD);
        ink.setTextSize(35);
        canvas.drawText(TextUtils.ellipsize(name,ink,860,TextUtils.TruncateAt.END).toString(),104,126,ink);
        canvas.save();
        canvas.translate(104,top);
        layout.draw(canvas);
        canvas.restore();
        ink.setTextSize(26);
        ink.setColor(dark?0xffa6b4c8:0xff66788c);
        canvas.drawText("Catogram",104,height-98,ink);
        ink.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText(time,976,height-98,ink);
        return image;
    }
}
