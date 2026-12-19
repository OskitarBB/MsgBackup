package com.msgbackup.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.*;

/** Shared visual tokens and accessible native components. No third-party dependencies. */
final class Design {
    final Context c;
    final boolean dark;
    final int bg, surface, ink, muted, accent, onAccent, soft, line, orange, orangeSoft,
            blue, blueSoft, purple, purpleSoft, danger, dangerSoft;
    Design(Context c) {
        this.c=c;
        dark=(c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;
        bg=dark?0xff211b18:0xfffaf7f1;
        surface=dark?0xff302824:0xfff1e9df;
        ink=dark?0xfff8efe5:0xff28211e;
        muted=dark?0xffc3b2a6:0xff68574e;
        accent=dark?0xffe49a80:0xffa64f36;
        onAccent=dark?0xff241914:0xffffffff;
        soft=dark?0xff46342b:0xffeaddce;
        line=dark?0xff544338:0xffdfd1c2;
        orange=dark?0xffffca75:0xff805000; orangeSoft=dark?0xff382b1e:0xfffff1d9;
        blue=dark?0xffb1c9b9:0xff416b55; blueSoft=dark?0xff2f4036:0xffe4ece3;
        purple=dark?0xffe5c5b1:0xff805944; purpleSoft=dark?0xff4a342c:0xfff3e5db;
        danger=dark?0xffffaa9e:0xffa72d26; dangerSoft=dark?0xff492923:0xffffe6e0;
    }
    int dp(int n){return Math.round(c.getResources().getDisplayMetrics().density*n);}
    void pad(View v,int n){int p=dp(n);v.setPadding(p,p,p,p);}
    LinearLayout col(){LinearLayout l=new LinearLayout(c);l.setOrientation(LinearLayout.VERTICAL);return l;}
    LinearLayout row(){LinearLayout l=new LinearLayout(c);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    GradientDrawable shape(int fill,int radius){
        GradientDrawable d=new GradientDrawable();d.setColor(fill);d.setCornerRadius(dp(radius));return d;
    }
    GradientDrawable outline(int fill,int radius){GradientDrawable d=shape(fill,radius);d.setStroke(dp(1),line);return d;}
    RippleDrawable ripple(int fill,int radius){
        return new RippleDrawable(ColorStateList.valueOf(dark?0x33ffffff:0x22a64f36),shape(fill,radius),shape(0xffffffff,radius));
    }
    TextView text(CharSequence value,int size,int color,boolean strong){
        TextView t=new TextView(c);t.setText(value);t.setTextColor(color);t.setTextSize(size);
        if(strong)t.setTypeface(Typeface.create("sans-serif",Typeface.BOLD));
        return t;
    }
    void add(LinearLayout p,View v,int gap){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(gap);p.addView(v,lp);
    }
    void section(LinearLayout p,String title){TextView t=text(title,19,ink,true);t.setPadding(0,dp(8),0,dp(8));add(p,t,2);}
    void note(LinearLayout p,String message){TextView t=text(message,14,muted,false);t.setLineSpacing(dp(2),1);add(p,t,10);}
    LinearLayout card(LinearLayout parent){
        LinearLayout panel=col();pad(panel,14);panel.setBackground(shape(surface,16));add(parent,panel,10);return panel;
    }
    Button button(String title,boolean primary,boolean destructive,View.OnClickListener handler){
        Button b=new Button(c);b.setAllCaps(false);b.setText(title);b.setTextSize(15);
        b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        b.setTextColor(ColorStateList.valueOf(destructive?danger:primary?onAccent:accent));
        b.setBackground(ripple(destructive?dangerSoft:primary?accent:soft,12));
        b.setMinHeight(dp(48));b.setMinimumHeight(dp(48));b.setPadding(dp(14),dp(10),dp(14),dp(10));
        b.setOnClickListener(handler);return b;
    }
    void buttonState(Button b,boolean enabled){b.setEnabled(enabled);b.setAlpha(enabled?1f:.45f);}
    EditText field(String hint,String value,boolean single){
        EditText e=new EditText(c);e.setSingleLine(single);e.setHint(hint);e.setText(value);
        e.setTextColor(ink);e.setHintTextColor(muted);e.setTextSize(15);
        e.setMinHeight(dp(48));e.setBackground(outline(soft,28));e.setPadding(dp(14),dp(10),dp(14),dp(10));return e;
    }
    EditText search(String hint,String value){
        EditText e=field(hint,value,true);
        android.graphics.drawable.Drawable icon=c.getDrawable(R.drawable.mb_search).mutate();
        icon.setTint(muted);icon.setBounds(0,0,dp(22),dp(22));
        e.setCompoundDrawables(icon,null,null,null);e.setCompoundDrawablePadding(dp(12));
        return e;
    }
    GradientDrawable edge(int fill,int radius,int stroke){
        GradientDrawable result=shape(fill,radius);result.setStroke(dp(1),stroke);return result;
    }
    static int avatarIndex(String key){return Math.floorMod(key.hashCode(),4);}
    Spinner spinner(String[] values,int selected){
        Spinner s=new Spinner(c);ArrayAdapter<String> adapter=new ArrayAdapter<>(c,android.R.layout.simple_spinner_dropdown_item,values);
        s.setAdapter(adapter);s.setSelection(selected);s.setMinimumHeight(dp(48));s.setPadding(dp(9),0,dp(9),0);
        return s;
    }
    ImageView icon(int resource,int color){
        ImageView v=new ImageView(c);v.setImageResource(resource);v.setColorFilter(color);
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);return v;
    }
    ImageView badge(int resource,int color,int fill){
        ImageView v=icon(resource,color);pad(v,10);v.setBackground(shape(fill,15));return v;
    }
    void empty(LinearLayout p,String title,String detail){
        LinearLayout panel=card(p);panel.setGravity(Gravity.CENTER);
        panel.addView(badge(R.drawable.mb_archive,accent,soft),dp(52),dp(52));
        TextView t=text(title,18,ink,true);t.setGravity(Gravity.CENTER);add(panel,t,6);
        TextView d=text(detail,14,muted,false);d.setGravity(Gravity.CENTER);add(panel,d,0);
    }
}
