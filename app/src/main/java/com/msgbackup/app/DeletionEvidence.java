package com.msgbackup.app;
import org.json.JSONObject;
import java.util.Locale;
final class DeletionEvidence {
    // An explicit notification phrase is a hint, never a verified remote deletion.
    static boolean reported(JSONObject row){
        String pkg=row.optString("pkg"),kind=row.optString("kind");
        if(!pkg.equals("com.whatsapp")&&!pkg.equals("com.whatsapp.w4b"))return false;
        if(!History.MESSAGE.equals(kind)&&!History.POST.equals(kind)&&!History.UPDATE.equals(kind))return false;
        String text=row.optString("body").replaceAll("[\\p{Cf}]","").trim().toLowerCase(Locale.ROOT);
        if(text.endsWith("."))text=text.substring(0,text.length()-1);
        return text.equals("este mensaje fue eliminado")||text.equals("se eliminó este mensaje")||
            text.equals("este mensaje se eliminó")||text.equals("this message was deleted");
    }
}
