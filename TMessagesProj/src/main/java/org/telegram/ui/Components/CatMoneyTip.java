package org.telegram.ui.Components;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.Layout;
import android.text.Spanned;
import android.text.style.ClickableSpan;
import android.view.*;
import android.widget.*;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.Cells.ChatMessageCell;
import java.math.BigDecimal;
import java.util.regex.Matcher;
import static org.telegram.messenger.AndroidUtilities.dp;

/** A single-tap conversion anchored to the painted range, not to the chat row. */
public final class CatMoneyTip extends LinearLayout {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrow = new Path();
    private final TextView answer;
    private float tip;
    private boolean below;

    public static boolean show(ChatMessageCell cell, Layout layout, float ox, float oy, float x, float y) {
        if (!cell.isAttachedToWindow() || y-oy >= layout.getHeight()) return false;
        int line = layout.getLineForVertical((int)(y-oy));
        CharSequence text = layout.getText();
        int start = layout.getLineStart(line), end = layout.getLineEnd(line);
        Matcher m = CatMath.MONEY.matcher(text);
        // Include amounts where a space before the unit was a line break in the layout.
        m.region(Math.max(0,start-28), Math.min(text.length(),end+28)).useTransparentBounds(true);
        while (m.find()) {
            if (m.end() <= start || m.start() >= end || CatMath.currency(m).equals("RUB")) continue;
            if (text instanceof Spanned && ((Spanned)text).getSpans(m.start(),m.end(),ClickableSpan.class).length > 0) continue;
            Path selection = new Path();
            layout.getSelectionPath(Math.max(start,m.start()),Math.min(end,m.end()),selection);
            RectF rect = new RectF();
            selection.computeBounds(rect,true);
            rect.offset(ox,oy);
            if (!rect.contains(x,y)) continue;
            new CatMoneyTip(cell.getContext(),m.group()).display(cell,rect,CatMath.amount(m),CatMath.currency(m));
            return true;
        }
        return false;
    }

    private CatMoneyTip(Context context,String original) {
        super(context);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER);
        setWillNotDraw(false);
        paint.setColor(0xf5282b29);
        answer = line("…",17,Color.WHITE);
        answer.setTypeface(Typeface.DEFAULT_BOLD);
        line(original,14,0xffbfc1bf);
    }

    private TextView line(String value,int size,int color) {
        TextView row=new TextView(getContext());
        row.setTextSize(size);
        row.setTextColor(color);
        row.setText(value);
        row.setGravity(Gravity.CENTER);
        row.setSingleLine(true);
        row.setIncludeFontPadding(false);
        addView(row,-1,-2);
        return row;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float h=dp(7), edge=below?h:getHeight()-h;
        canvas.drawRoundRect(0,below?h:0,getWidth(),below?getHeight():edge,dp(12),dp(12),paint);
        arrow.rewind();
        arrow.moveTo(tip-h,edge);
        arrow.lineTo(tip,below?0:getHeight());
        arrow.lineTo(tip+h,edge);
        arrow.close();
        canvas.drawPath(arrow,paint);
    }

    private void display(ChatMessageCell cell,RectF rect,BigDecimal amount,String code) {
        int[] origin=new int[2];
        cell.getLocationInWindow(origin);
        View root=cell.getRootView();
        int center=origin[0]+Math.round(rect.centerX());
        int top=origin[1]+(int)rect.top;
        int bottom=origin[1]+(int)rect.bottom;
        int width=Math.min(root.getWidth()-dp(16), Math.max(dp(112), (int)answer.getPaint().measureText("≈ 000 000 ₽")+dp(28)));
        if (width <= 0) return;
        below=top<dp(160);
        setPadding(dp(8),dp(below?15:8),dp(8),dp(below?8:15));
        measure(MeasureSpec.makeMeasureSpec(width,MeasureSpec.EXACTLY),MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED));
        int left=Math.max(dp(8),Math.min(root.getWidth()-width-dp(8),center-width/2));
        tip=Math.max(dp(15),Math.min(width-dp(15),center-left));
        PopupWindow window=new PopupWindow(this,width,getMeasuredHeight(),false);
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setOutsideTouchable(true);
        setOnClickListener(v -> window.dismiss());
        GradientDrawable mark=new GradientDrawable();
        mark.setColor(0x3559a9ed);
        mark.setCornerRadius(dp(5));
        mark.setBounds((int)rect.left-dp(1),(int)rect.top,(int)rect.right+dp(1),(int)rect.bottom);
        var message=cell.getMessageObject();
        int[] now=new int[2];
        ViewTreeObserver.OnPreDrawListener watcher=() -> {
            cell.getLocationInWindow(now);
            if (cell.getMessageObject()!=message || now[0]!=origin[0] || now[1]!=origin[1]) window.dismiss();
            return true;
        };
        View.OnAttachStateChangeListener attach=new View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(View v) {}
            public void onViewDetachedFromWindow(View v) { window.dismiss(); }
        };
        Runnable timeout=window::dismiss;
        window.setOnDismissListener(() -> {
            removeCallbacks(timeout);
            cell.getOverlay().remove(mark);
            cell.removeOnAttachStateChangeListener(attach);
            if (root.getViewTreeObserver().isAlive()) root.getViewTreeObserver().removeOnPreDrawListener(watcher);
        });
        window.showAtLocation(root,Gravity.LEFT|Gravity.TOP,left,below?bottom+dp(2):top-getMeasuredHeight()-dp(2));
        cell.getOverlay().add(mark);
        cell.addOnAttachStateChangeListener(attach);
        root.getViewTreeObserver().addOnPreDrawListener(watcher);
        postDelayed(timeout,16000);
        CatInline.requestRates(table -> {
            if (!window.isShowing() || cell.getMessageObject()!=message) return;
            BigDecimal rate=table==null?null:table.rub.get(code);
            String label=rate==null?LocaleController.getString(R.string.CatRateError):CatMath.inRubles(amount,rate);
            float natural=answer.getPaint().measureText(label);
            if (natural>width-dp(18)) answer.setTextScaleX((width-dp(18))/natural);
            answer.setText(label);
            if (rate!=null) answer.setContentDescription(label+", "+LocaleController.getString(R.string.CatRate)+" "+table.date);
            removeCallbacks(timeout);
            postDelayed(timeout,5000);
        });
    }
}
