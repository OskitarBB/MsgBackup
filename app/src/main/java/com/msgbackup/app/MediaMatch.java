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
}
