package com.msgbackup.app;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Notification wording is evidence of a type, not a remote attachment identifier. */
final class MediaMatch {
    static String type(String body){
        if(body==null)return "";
        String s=body.toLowerCase(Locale.ROOT).replaceAll("^[^\\p{L}\\p{N}]+","").trim();
        if(s.matches("(?s)^(envió|envio|sent|enviou) (un |una |a |an |um |uma )?(mensaje de voz|nota de voz|audio|voice message|voice note|áudio|mensagem de voz).*"))return "audio/";
        if(s.matches("(?s)^(envió|envio|sent|enviou) (un |una |a |an |um |uma )?(video|vídeo).*"))return "video/";
        if(s.matches("(?s)^(envió|envio|sent|enviou) (un |una |a |an |um |uma )?(foto|imagen|image|photo|sticker|gif).*"))return "image/";
        if(s.matches("(?s)^(envió|envio|sent|enviou) (un |una |a |an |um |uma )?(pdf|documento|document|archivo|file|adjunto).*"))return "document";
        return "";
    }
    static boolean matchesType(String kind,String mime){
        if(kind.equals("document"))return !mime.startsWith("image/")&&!mime.startsWith("video/")&&!mime.startsWith("audio/");
        return !kind.isEmpty()&&mime.startsWith(kind);
    }
    static boolean typedPdfName(String body,String filename){
        if(body==null||filename==null||!filename.toLowerCase(Locale.ROOT).endsWith(".pdf"))return false;
        String clean=body.replaceAll("^[^\\p{L}\\p{N}]+","").trim();
        Matcher m=Pattern.compile("(?iu)^envi[óo] un pdf[.:]*\\s*:\\s*(.+?)(?:\\s*\\(\\d+ p[áa]ginas?\\))?$").matcher(clean);
        if(!m.matches())return false;
        String exact=m.group(1).trim(), stem=filename.substring(0,filename.length()-4);
        return exact.equalsIgnoreCase(stem)||exact.equalsIgnoreCase(filename);
    }
    // Require canonical duration wording, not an arbitrary number in a caption.
    static long noticeDuration(String body){
        String kind=type(body);
        if(!kind.equals("video/")&&!kind.equals("audio/"))return -1;
        Matcher m=Pattern.compile("(?iu)^[^\\p{L}\\p{N}]*(?:envi[óo]|sent|enviou) (?:un |una |a |an |um |uma )?(?:mensaje de voz|nota de voz|audio|voice message|voice note|áudio|mensagem de voz|video|vídeo)[. ]*\\((\\d{1,3}):(\\d{2})(?::(\\d{2}))?\\)$").matcher(body.trim());
        if(!m.matches())return -1;
        long a=Long.parseLong(m.group(1)),b=Long.parseLong(m.group(2));
        if(b>=60)return -1;
        if(m.group(3)==null)return a*60+b;
        long c=Long.parseLong(m.group(3));return c<60?a*3600+b*60+c:-1;
    }
    static boolean durationMatches(String body,String mime,long millis,long delta){
        long seconds=noticeDuration(body);
        return seconds>=1&&millis>0&&delta>=0&&delta<=30000L&&matchesType(type(body),mime)
            &&Math.abs(millis-seconds*1000L)<=1000L;
    }
}
