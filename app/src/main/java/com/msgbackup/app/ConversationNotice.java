package com.msgbackup.app;

import java.util.Locale;
import java.util.regex.Pattern;

/** Classify only well-identified WhatsApp service notices, not conversations by keyword alone. */
final class ConversationNotice {
    private static final Pattern TRANSFER=Pattern.compile(
        "^(?:sending|uploading|downloading|enviando|subiendo|descargando|baixando)\\s+(?:(?:a|an|un|una|um|uma|[0-9]+)\\s+)?(?:video[s]?|v[ií]deo[s]?|photo[s]?|image[s]?|foto[s]?|imagen(?:es)?|audio[s]?|[áa]udio[s]?|file[s]?|archivo[s]?|arquivo[s]?|document[s]?|documento[s]?|media|multimedia)(?:\\b|\\s|[.:…]).*$",
        Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE);
    private static final Pattern SERVICE=Pattern.compile(
        "^(?:checking for new messages|buscando mensajes nuevos|comprobando (?:si hay )?mensajes nuevos|verificando (?:se h[aá] )?novas mensagens|[0-9]+ new messages(?: from [0-9]+ chats?)?|[0-9]+ mensajes nuevos(?: de [0-9]+ chats?)?|backing up messages|creando copia de seguridad|haciendo copia de seguridad|preparando copia de seguridad|backup in progress)[.!… ]*$",
        Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE);
    private static String normalized(String s){return s==null?"":s.trim().toLowerCase(Locale.ROOT);}
    static boolean whatsapp(String pkg){return "com.whatsapp".equals(pkg)||"com.whatsapp.w4b".equals(pkg);}
    static boolean noIdentity(String pkg,String topic){
        if(!whatsapp(pkg))return false;
        String t=normalized(topic);
        return t.isEmpty()||t.equals(pkg);
    }
    static boolean brand(String pkg,String topic){
        if(!whatsapp(pkg))return false;
        String t=normalized(topic);
        return t.equals("whatsapp")||t.equals("whatsapp business");
    }
    static boolean visible(String pkg,String topic,String body,String kind){
        if(!whatsapp(pkg))return true;
        if(noIdentity(pkg,topic))return false;
        if(!brand(pkg,topic))return true;
        // A genuine structured message in a group named WhatsApp is not a transfer notice.
        if("message".equals(kind))return true;
        String b=normalized(body);
        return !b.isEmpty()&&!TRANSFER.matcher(b).matches()&&!SERVICE.matcher(b).matches();
    }
}
