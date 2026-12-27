package org.telegram.ui.Components;

import android.text.*;
import android.view.*;
import android.widget.*;
import org.telegram.messenger.*;
import org.telegram.ui.ActionBar.Theme;
import java.io.*;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.concurrent.*;
import static org.telegram.messenger.AndroidUtilities.dp;

final class CatInline implements TextWatcher, View.OnAttachStateChangeListener {
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static CatMath.Rates rates;
    private static long fetched;
    private final EditText field;
    private PopupWindow popup;
    private final Runnable evaluate = this::evaluate;
    CatInline(EditText field) {
        this.field = field;
        field.addTextChangedListener(this);
        field.addOnAttachStateChangeListener(this);
    }
    public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
    public void onTextChanged(CharSequence s,int start,int before,int count) {}
    public void onViewAttachedToWindow(View v) {}
    public void onViewDetachedFromWindow(View v) { reset(); }
    private void reset() {
        field.removeCallbacks(evaluate);
        if (popup!=null) { popup.dismiss(); popup=null; }
    }
    public void afterTextChanged(Editable s) {
        reset();
        if (s.length()>1 && s.length()<=97 && s.charAt(0)=='=') field.postDelayed(evaluate,300);
    }
    private void evaluate() {
        if (!field.isAttachedToWindow() || !field.hasFocus()) return;
        String raw=field.getText().toString();
        if (!raw.startsWith("=")) return;
        String query=raw.substring(1).trim();
        Matcher match=CatMath.CURRENCY.matcher(query);
        if (!match.matches()) {
            String result=CatMath.calculate(query);
            if(result!=null) show(raw,result,result);
            return;
        }
        requestRates(table -> {
            String value=table==null ? null : table.convert(match);
            String label=value==null ? LocaleController.getString(R.string.CatRateError) : value+" · "+LocaleController.getString(R.string.CatRate)+" "+table.date;
            show(raw,label,value);
        });
    }
    static void requestRates(java.util.function.Consumer<CatMath.Rates> callback) {
        worker.execute(() -> {
            CatMath.Rates result=null;
            try {
                if(rates==null || System.currentTimeMillis()-fetched>3600000L) {
                    var c=new URL("https://www.cbr.ru/scripts/XML_daily.asp").openConnection();
                    c.setConnectTimeout(6000);
                    c.setReadTimeout(7000);
                    try(InputStream in=c.getInputStream(); ByteArrayOutputStream data=new ByteArrayOutputStream()) {
                        byte[] b=new byte[4096];
                        for(int n;(n=in.read(b))!=-1;) {
                            if(data.size()+n>500000) throw new IOException();
                            data.write(b,0,n);
                        }
                        rates=new CatMath.Rates(data.toString("windows-1251"));
                        fetched=System.currentTimeMillis();
                    }
                }
                result=rates;
            } catch(Exception ignored) {}
            CatMath.Rates table=result;
            AndroidUtilities.runOnUIThread(() -> callback.accept(table));
        });
    }
    private void show(String raw,String label,String value) {
        if (!field.isShown() || !field.hasWindowFocus() || !field.hasFocus() || !raw.contentEquals(field.getText())) return;
        reset();
        TextView chip=new TextView(field.getContext());
        chip.setText(label);
        chip.setTextSize(15);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(16),0,dp(16),0);
        chip.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        chip.setBackground(Theme.createRoundRectDrawable(dp(16),Theme.getColor(Theme.key_dialogBackground)));
        popup=new PopupWindow(chip,-2,dp(46),false);
        popup.setElevation(dp(6));
        popup.setOutsideTouchable(true);
        chip.setOnClickListener(v -> {
            reset();
            if(value!=null && raw.contentEquals(field.getText())) field.getText().replace(0,raw.length(),value);
        });
        popup.showAsDropDown(field,0,-field.getHeight()-dp(54));
    }
}
