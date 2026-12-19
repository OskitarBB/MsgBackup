package com.msgbackup.app;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.os.Bundle;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.security.GeneralSecurityException;

import org.json.*;

public final class Checks extends Instrumentation {

    private int passed;
    private final StringBuilder stressSummary=new StringBuilder();

    @Override
    public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    private void check(boolean ok, String name) {
        if (!ok) {
            throw new AssertionError(name);
        }
        passed++;
    }

    private void stressSql(){
        try(android.database.sqlite.SQLiteDatabase db=android.database.sqlite.SQLiteDatabase.create(null)){
            db.execSQL("CREATE TABLE observations(id TEXT PRIMARY KEY,stream TEXT,pkg TEXT,source TEXT,topic TEXT,sender TEXT,body TEXT,kind TEXT,at INTEGER,sent INTEGER,linked INTEGER,chat_key TEXT)");
            db.execSQL("CREATE INDEX chat_time_idx ON observations(chat_key,at DESC)");
            db.execSQL("CREATE INDEX time_idx ON observations(at)");
            db.execSQL("CREATE INDEX package_time_idx ON observations(pkg,at)");
            Map<String,Integer> latest=new HashMap<>();
            int prev=0;
            try(android.database.sqlite.SQLiteStatement ins=db.compileStatement("INSERT INTO observations VALUES(?, '', 'com.msgbackup.fixture', '42', '', '', '', ?, ?, 0, 0, ?)")){
                for(int size:new int[]{1000,10000,50000}){
                    db.beginTransaction();
                    try{
                        for(int i=prev+1;i<=size;i++){
                            String key="chat"+(i%100),kind=i%13==0?History.REMOVE:i%17==0?History.GROUP:History.MESSAGE;
                            ins.bindString(1,"qa-"+i);ins.bindString(2,kind);ins.bindLong(3,i);ins.bindString(4,key);ins.executeInsert();
                            if(!History.REMOVE.equals(kind)&&!History.GROUP.equals(kind))latest.put(key,i);
                        }
                        db.setTransactionSuccessful();
                    }finally{db.endTransaction();}
                    prev=size;
                    List<Integer> expected=new ArrayList<>(latest.values());expected.sort(Collections.reverseOrder());
                    long start=android.os.SystemClock.elapsedRealtimeNanos();
                    boolean home=true;int n=0;
                    try(android.database.Cursor cur=db.rawQuery(History.CHAT_LIST_SQL,new String[]{"0",History.REMOVE,History.GROUP,"0",History.REMOVE,History.GROUP,"17"})){
                        while(cur.moveToNext()){if(n>=17||cur.getLong(8)!=expected.get(n))home=false;n++;}
                    }
                    long homeUs=(android.os.SystemClock.elapsedRealtimeNanos()-start)/1000;
                    boolean chat=true;int count=0;long last=Long.MAX_VALUE;
                    start=android.os.SystemClock.elapsedRealtimeNanos();
                    try(android.database.Cursor cur=db.query("observations",History.COLUMNS,History.VISIBLE_CHAT_CLAUSE,
                        new String[]{"chat1","com.msgbackup.fixture","0",History.GROUP,History.REMOVE},null,null,"at DESC, rowid DESC","13")){
                        while(cur.moveToNext()){
                            long at=cur.getLong(8);if(at>=last||at%100!=1||at%13==0||at%17==0)chat=false;
                            last=at;count++;
                        }
                    }
                    long chatUs=(android.os.SystemClock.elapsedRealtimeNanos()-start)/1000;
                    check(home&&n==17&&chat&&count==Math.min(13,(int)android.database.DatabaseUtils.queryNumEntries(db,"observations",History.VISIBLE_CHAT_CLAUSE,new String[]{"chat1","com.msgbackup.fixture","0",History.GROUP,History.REMOVE})),
                        "Indexed synthetic stress "+size);
                    stressSummary.append("STRESS_SQL ").append(size).append(" rows; home=").append(homeUs).append(" us; chat=").append(chatUs).append(" us\n");
                }
            }
        }
    }

    @Override
    public void onStart() {

        Bundle result = new Bundle();

        Context c = getTargetContext();

        Media media = new Media(c);

        String id = UUID.randomUUID().toString();
        String sensitiveId = UUID.randomUUID().toString();

        String hash = null;

        File exportDir = null;
        File restoreDir = null;
        File duplicateDir = null;

        char[] password =
            "MsgBackup-QA-Password".toCharArray();

        try {

            check(StoragePolicy.fits(0,0,2*StoragePolicy.GIB),"Unlimited policy permits 2 GiB");
            check(StoragePolicy.fits(256*StoragePolicy.MIB,0,256*StoragePolicy.MIB),"File limit inclusive");
            check(!StoragePolicy.fits(256*StoragePolicy.MIB,0,256*StoragePolicy.MIB+1),"File limit overflow rejected");
            check(!StoragePolicy.fits(StoragePolicy.GIB,StoragePolicy.GIB,1),"Full quota rejected");
            check(!StoragePolicy.fits(Long.MAX_VALUE,Long.MAX_VALUE,1),"Quota arithmetic overflow avoided");
            check(StoragePolicy.spaceFits(1024,512,512),"Reserve boundary allowed");
            check(!StoragePolicy.spaceFits(1024,512,513),"Reserve cannot be crossed");
            check(!StoragePolicy.spaceFits(0,512,0),"Low space rejected");
            check(StoragePolicy.encryptedBytes(65536)==65536+64+40,"Frame overhead includes terminator");
            check(StoragePolicy.encryptedBytes(2*StoragePolicy.GIB)>2*StoragePolicy.GIB&&MediaVault.MAX>2*StoragePolicy.GIB,"Large file format capacity");
            android.content.SharedPreferences sp=c.getSharedPreferences("storage_policy",0);
            java.util.Map<String,?> savedPolicy=sp.getAll();
            try{
                sp.edit().putLong("file",2).putLong("quota",0).putLong("reserve",0).commit();
                boolean limited=false;
                try{media.importStream(new ByteArrayInputStream(new byte[]{1,2,3}),"limit-test.txt","text/plain",false,0,false);}
                catch(StoragePolicy.Limited e){limited=true;}
                check(limited,"Streaming file rule enforced without declared size");
                sp.edit().putLong("file",0).putLong("quota",1).commit();
                boolean quotaLimited=false;
                byte[] synthetic=UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8);
                String extra=null;
                try{extra=media.importStream(new ByteArrayInputStream(synthetic),"quota-test.txt","text/plain",false,0,false);}
                catch(StoragePolicy.Limited e){quotaLimited=true;}
                finally{if(extra!=null)media.delete(extra);}
                check(quotaLimited,"New unique file cannot exceed library quota");
                sp.edit().putLong("file",0).putLong("quota",0).commit();
                File large=File.createTempFile("qa-large-",".enc",c.getCacheDir());
                final long length=257*StoragePolicy.MIB;
                try{
                    InputStream generated=new InputStream(){
                        long remaining=length;
                        @Override public int read(){if(remaining==0)return -1;remaining--;return 42;}
                        @Override public int read(byte[] b,int off,int len){
                            if(len==0)return 0;if(remaining==0)return -1;
                            int n=(int)Math.min(remaining,len);Arrays.fill(b,off,off+n,(byte)42);remaining-=n;return n;
                        }
                    };
                    MediaVault.Result big=MediaVault.write(c,generated,large);
                    long read=0;boolean valid=true;
                    try(InputStream in=MediaVault.open(c,large,big.hash,big.size)){
                        byte[] chunk=new byte[65536];int n;
                        while((n=in.read(chunk))!=-1){read+=n;if(chunk[0]!=42||chunk[n-1]!=42)valid=false;}
                    }
                    check(big.size==length&&read==length&&valid,"257 MiB encrypted streaming round trip");
                }finally{large.delete();}

            }finally{
                android.content.SharedPreferences.Editor restore=sp.edit().clear();
                for(java.util.Map.Entry<String,?> entry:savedPolicy.entrySet())if(entry.getValue() instanceof Long)restore.putLong(entry.getKey(),(Long)entry.getValue());
                restore.commit();
            }

            CaptureDiagnostics.enable(c,false);CaptureDiagnostics.reset(c);
            CaptureDiagnostics.add(c,"saved");
            check(CaptureDiagnostics.count(c,"saved")==0,"Diagnostics disabled does not count");
            CaptureDiagnostics.enable(c,true);
            CaptureDiagnostics.add(c,"saved");CaptureDiagnostics.add(c,"received");
            check(CaptureDiagnostics.count(c,"saved")==1&&CaptureDiagnostics.count(c,"received")==1,"Diagnostics aggregate counters");
            CaptureDiagnostics.enable(c,false);CaptureDiagnostics.reset(c);
            check(CaptureDiagnostics.count(c,"saved")==0,"Diagnostics erased");
            long now = System.currentTimeMillis();

            JSONObject record = new JSONObject()
                .put("id", id)
                .put("stream", UUID.randomUUID().toString())
                .put("pkg", "com.msgbackup.fixture")
                .put("source", "42")
                .put("topic", "Ensayo de copia local")
                .put("sender", "Contacto ficticio")
                .put("body", "Mensaje ficticio de laboratorio")
                .put("kind", History.POST)
                .put("at", now)
                .put("sent", now)
                .put("linked", 0);

            // Re-created notifications may have a different stream but retain the source timestamp.
            String editTopic="Ensayo de versiones "+UUID.randomUUID().toString().replaceAll("[0-9-]","x");
            JSONObject original=new JSONObject(record.toString()).put("id",UUID.randomUUID().toString())
                .put("topic",editTopic).put("kind",History.MESSAGE).put("at",now-12*60000L).put("sent",now-12*60000L);
            JSONObject second=new JSONObject(original.toString()).put("id",UUID.randomUUID().toString())
                .put("stream",UUID.randomUUID().toString()).put("body","Texto revisado").put("at",now-6*60000L);
            JSONObject third=new JSONObject(second.toString()).put("id",UUID.randomUUID().toString())
                .put("stream",UUID.randomUUID().toString()).put("body","Texto final").put("at",now);
            JSONObject otherSender=new JSONObject(original.toString()).put("id",UUID.randomUUID().toString())
                .put("sender","Otro contacto").put("at",now-60000L);
            JSONObject otherTime=new JSONObject(original.toString()).put("id",UUID.randomUUID().toString())
                .put("sent",now-11*60000L);
            JSONObject missing=new JSONObject(original.toString()).put("sent",0);
            check(History.versionIdentity(original).equals(History.versionIdentity(third)),"Versions across notification lifetimes");
            check(!History.versionIdentity(original).equals(History.versionIdentity(otherSender)),"Different senders not combined");
            check(!History.versionIdentity(original).equals(History.versionIdentity(otherTime)),"Different source timestamps not combined");
            check(History.versionIdentity(missing)==null,"No timestamp no candidate");
            check(!History.versionIdentity(original).equals(History.versionIdentity(new JSONObject(original.toString()).put("topic","Otro chat"))),"Different chat not combined");
            try{
                History.restoreRows(c,new JSONArray().put(original).put(second).put(third).put(otherSender).put(otherTime));
                JSONArray newest=History.visibleChatRows(c,original.optString("pkg"),editTopic,1,null);
                List<JSONObject> expanded=History.expandVersions(c,original.optString("pkg"),editTopic,newest,1,null);
                check(expanded.size()==3&&expanded.get(0).optString("id").equals(original.optString("id"))
                    &&expanded.get(1).optString("id").equals(second.optString("id"))
                    &&expanded.get(2).optString("id").equals(third.optString("id")),"Earlier versions outside page in chronological order");
            }finally{for(JSONObject item:Arrays.asList(original,second,third,otherSender,otherTime))History.delete(c,item.optString("id"));}
            CaptureDiagnostics.enable(c,true);
            CaptureDiagnostics.add(c,"individual");CaptureDiagnostics.add(c,"summaryReceived");CaptureDiagnostics.add(c,"mediaUri");
            check(CaptureDiagnostics.count(c,"individual")==1&&CaptureDiagnostics.count(c,"summaryReceived")==1&&CaptureDiagnostics.count(c,"mediaUri")==1,"New diagnostic counters");
            CaptureDiagnostics.enable(c,false);CaptureDiagnostics.reset(c);

            android.net.Uri publicTree=android.net.Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AAndroid%2Fmedia%2Fcom.whatsapp%2FWhatsApp%2FMedia");
            android.net.Uri privateTree=android.net.Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AAndroid%2Fdata%2Fcom.whatsapp");
            android.net.Uri hiddenTree=android.net.Uri.parse(publicTree.toString()+"%2F.Statuses");
            check("com.whatsapp".equals(AutoMedia.source(publicTree)),"Public media tree accepted");
            check(AutoMedia.source(privateTree)==null&&AutoMedia.source(hiddenTree)==null,"Private and hidden trees refused");
            check(AutoMedia.source(android.net.Uri.parse(publicTree.toString()+"%2FWhatsApp%20Images%2FSent"))==null,"Sent directory refused");
            check(AutoMedia.supported("ejemplo.webp")&&AutoMedia.supported("nota.opus")&&AutoMedia.supported("documento.pdf"),"Media extensions accepted");
            check(!AutoMedia.supported(".foto.jpg")&&!AutoMedia.supported("carpeta/foto.jpg")&&!AutoMedia.supported("archivo.apk"),"Hidden, path and executable refused");
            check(AutoMedia.allowedRelative("WhatsApp Video/prueba.mp4")&&AutoMedia.allowedRelative("WhatsApp Business Documents/informe.pdf"),"Expanded shared media paths accepted");
            check(AutoMedia.allowedRelative("WhatsApp Voice Notes/202650/nota.opus"),"Dated voice note directory accepted");
            check(!AutoMedia.allowedRelative("WhatsApp Images/Sent/foto.jpg")&&!AutoMedia.allowedRelative("WhatsApp Video/Private/video.mp4"),"Sent and private folders rejected");
            check(!AutoMedia.allowedRelative(".Statuses/estado.jpg")&&!AutoMedia.allowedRelative("../foto.jpg")&&!AutoMedia.allowedRelative("WhatsApp Images/../foto.jpg"),"Hidden and traversal paths rejected");
            check(!AutoMedia.allowedRelative("WhatsApp Documents/archivo.apk")&&!AutoMedia.allowedRelative("Camera/foto.jpg"),"Executable and unrelated folders rejected");
            check(AutoMedia.category("prueba.mp4").equals("autoVideo")&&AutoMedia.category("nota.opus").equals("autoAudio")&&AutoMedia.category("informe.pdf").equals("autoDocument"),"Separate media type diagnostics");
            check(AutoMedia.category("foto.jpg").equals("autoImage")&&AutoMedia.category("sticker.webp").equals("autoSticker"),"Image and WebP diagnostics");
            check(AutoMedia.supported("video.mkv")&&AutoMedia.supported("voz.amr")&&AutoMedia.supported("video.3gpp"),"Additional video and audio formats");

            check(AutoMedia.filenameMention("Archivo: informe.pdf","informe.pdf")&&!AutoMedia.filenameMention("Otro informe.pdf.zip","informe.pdf"),"Exact file name boundary");
            JSONObject candidate=new JSONObject(record.toString()).put("pkg","com.whatsapp").put("body","Documento: informe.pdf");
            check(id.equals(AutoMedia.uniqueCandidate(new JSONArray().put(candidate),"com.whatsapp","informe.pdf",now)),"Unique explicit filename candidate");
            JSONObject another=new JSONObject(candidate.toString()).put("id",UUID.randomUUID().toString()).put("topic","Otro chat");
            check(AutoMedia.uniqueCandidate(new JSONArray().put(candidate).put(another),"com.whatsapp","informe.pdf",now)==null,"Ambiguous cross-chat candidate refused");
            check(AutoMedia.uniqueCandidate(new JSONArray().put(candidate),"com.whatsapp","informe.pdf",now+180000L)==null
                &&AutoMedia.uniqueCandidate(new JSONArray().put(candidate),"com.whatsapp.w4b","informe.pdf",now)==null,"Stale and wrong source refused");
            check(MediaMatch.type("🎙️ Envió un mensaje de voz. (0:04)").equals("audio/"),"Voice notice classified");
            check(MediaMatch.type("🎥 Envió un video. (0:11)").equals("video/"),"Video notice classified");
            check(MediaMatch.type("📄 Envió un PDF.: VERANO_2027 (4 páginas)").equals("document"),"PDF notice classified");
            check(MediaMatch.type("Me gusta ese video").isEmpty(),"Ordinary text is not media notice");
            check(MediaMatch.typedPdfName("📄 Envió un PDF.: VERANO_2027 (4 páginas)","VERANO_2027.pdf"),"Typed PDF stem exact");
            check(!MediaMatch.typedPdfName("Envió un PDF.: VERANO_2027 (4 páginas)","VERANO_20270.pdf"),"Similar stem refused");
            check(!MediaMatch.typedPdfName("Envió un PDF.: VERANO_2027 (4 páginas)","VERANO_2027.mp4"),"Wrong extension refused");
            JSONObject typed=new JSONObject(candidate.toString()).put("body","📄 Envió un PDF.: VERANO_2027 (4 páginas)");
            check(id.equals(AutoMedia.uniqueCandidate(new JSONArray().put(typed),"com.whatsapp","VERANO_2027.pdf",now)),"Unique typed PDF notice linked");
            check(AutoMedia.uniqueCandidate(new JSONArray().put(typed).put(new JSONObject(another.toString()).put("body","Envió un PDF.: VERANO_2027 (4 páginas)")),"com.whatsapp","VERANO_2027.pdf",now)==null,"Ambiguous typed PDF refused");
            check(MediaMatch.noticeDuration("🎙️ Envió un mensaje de voz. (0:04)")==4
                &&MediaMatch.noticeDuration("Envió un video. (1:02:03)")==3723,"Media duration parsed");
            check(MediaMatch.noticeDuration("Envió un video. (0:67)")==-1
                &&MediaMatch.noticeDuration("Envió un video. (0:04) texto")==-1,"Malformed duration or caption rejected");
            check(MediaMatch.durationMatches("Envió un mensaje de voz. (0:04)","audio/ogg",4200,1000)
                &&!MediaMatch.durationMatches("Envió un mensaje de voz. (0:04)","audio/ogg",9000,1000),"Duration evidence required");
            check(!MediaMatch.durationMatches("Envió un video. (0:04)","audio/ogg",4000,1000)
                &&!MediaMatch.durationMatches("Envió un video. (0:04)","video/mp4",4000,31000),"Wrong type or distant time rejected");
            JSONObject voice=new JSONObject(candidate.toString()).put("body","🎙️ Envió un mensaje de voz. (0:04)");
            check(AutoMedia.candidates(new JSONArray().put(voice),"com.whatsapp","PTT-QA.opus","audio/ogg",now,4000).equals(java.util.Collections.singletonList(id)),"Duration candidate");
            JSONObject voiceOther=new JSONObject(voice.toString()).put("id",UUID.randomUUID().toString()).put("topic","Otro chat");
            check(AutoMedia.candidates(new JSONArray().put(voice).put(voiceOther),"com.whatsapp","PTT-QA.opus","audio/ogg",now,4000).size()==2,"Ambiguous voices detected");
            check(AutoMedia.candidates(new JSONArray().put(typed),"com.whatsapp","VERANO_2027.pdf","application/pdf",now+60000,-1).equals(java.util.Collections.singletonList(id)),"Delayed document matched by name");
            check(AutoMedia.candidates(new JSONArray().put(voice),"com.whatsapp.w4b","PTT-QA.opus","audio/ogg",now,4000).isEmpty(),"No cross-package duration match");
            check(MediaMatch.matchesType("audio/","audio/ogg")&&!MediaMatch.matchesType("audio/","video/mp4"),"Suggestion MIME filter");
            check(ConversationScreen.mediaWidth("image/webp")==96&&ConversationScreen.mediaHeight("image/webp")==96&&ConversationScreen.mediaHeight("video/mp4")<=140,"Compact thumbnail limits");
            android.content.res.Configuration linenLight=new android.content.res.Configuration(c.getResources().getConfiguration());
            linenLight.uiMode=(linenLight.uiMode & ~android.content.res.Configuration.UI_MODE_NIGHT_MASK)|android.content.res.Configuration.UI_MODE_NIGHT_NO;
            android.content.res.Configuration linenDark=new android.content.res.Configuration(linenLight);
            linenDark.uiMode=(linenDark.uiMode & ~android.content.res.Configuration.UI_MODE_NIGHT_MASK)|android.content.res.Configuration.UI_MODE_NIGHT_YES;
            Design linenDay=new Design(c.createConfigurationContext(linenLight)),linenNight=new Design(c.createConfigurationContext(linenDark));
            check(!linenDay.dark&&linenNight.dark&&linenDay.bg==0xfffaf7f1&&linenNight.bg==0xff211b18,"Linen themes");
            check(Design.avatarIndex("Mamá")>=0&&Design.avatarIndex("Mamá")<4&&Design.avatarIndex("Mamá")==Design.avatarIndex("Mamá"),"Stable avatar palette");
            check(ConversationScreen.plainMediaNotice("📸 Envió una foto.")&&ConversationScreen.plainMediaNotice("🎙️ Envió un mensaje de voz. (0:04)"),"Generic media notice can be represented by local attachment");
            check(!ConversationScreen.plainMediaNotice("Envió una foto. Este es mi texto")&&!ConversationScreen.plainMediaNotice("Envió un PDF.: VERANO_2027 (4 páginas)"),"Caption and document name are preserved");
            Calendar dateNow=Calendar.getInstance();dateNow.clear();dateNow.set(2026,Calendar.DECEMBER,18,12,0,0);
            Calendar dateEarlier=(Calendar)dateNow.clone();dateEarlier.add(Calendar.DAY_OF_YEAR,-1);
            check(ConversationScreen.compactDate(dateEarlier.getTimeInMillis(),dateNow.getTimeInMillis()).equals("Ayer"),"Yesterday label");
            dateEarlier.add(Calendar.DAY_OF_YEAR,-1);
            boolean shortCurrent=ConversationScreen.compactDate(dateEarlier.getTimeInMillis(),dateNow.getTimeInMillis()).equals("16/12");
            dateEarlier.set(2025,Calendar.DECEMBER,16,12,0,0);
            check(shortCurrent&&ConversationScreen.compactDate(dateEarlier.getTimeInMillis(),dateNow.getTimeInMillis()).equals("16/12/25"),"Compact dates retain different year");
            check(DeletionEvidence.reported(new JSONObject(candidate.toString()).put("body","Se eliminó este mensaje.")),"Explicit deletion wording");
            check(!DeletionEvidence.reported(new JSONObject(candidate.toString()).put("kind",History.REMOVE).put("body","Se eliminó este mensaje."))
                &&!DeletionEvidence.reported(new JSONObject(candidate.toString()).put("body","Mensaje eliminado de prueba")),"Ordinary removal or similar text is not deletion evidence");
            check(!DeletionEvidence.reported(new JSONObject(candidate.toString()).put("pkg","com.msgbackup.fixture").put("body","This message was deleted")),"Only authorized WhatsApp wording interpretation");
            boolean cancelled=false;
            try{media.importStream(new ByteArrayInputStream("cancelled-folder-test".getBytes(StandardCharsets.UTF_8)),"cancel.txt","text/plain",false,now,false,()->false);}
            catch(IOException expected){cancelled=true;}
            check(cancelled,"Cancelled file import cannot commit");
            boolean changedSize=false;
            try{media.importStream(new ByteArrayInputStream(new byte[]{1,2,3}),"size-check.txt","text/plain",false,now,false,()->true,4);}
            catch(IOException expected){changedSize=true;}
            check(changedSize,"Changed file size cannot commit");
            android.graphics.Bitmap sample=android.graphics.Bitmap.createBitmap(8,8,android.graphics.Bitmap.Config.ARGB_8888);
            Bundle picture=new Bundle();
            picture.putParcelable(android.app.Notification.EXTRA_PICTURE,sample);
            check(CaptureService.previewBitmap(c,picture)!=null,"Published bitmap preview supported");
            if(android.os.Build.VERSION.SDK_INT>=31){
                picture.clear();picture.putParcelable(android.app.Notification.EXTRA_PICTURE_ICON,android.graphics.drawable.Icon.createWithBitmap(sample));
                check(CaptureService.previewBitmap(c,picture)!=null,"Published picture icon preview supported");
            }else check(true,"Picture icon not applicable before Android 12");
            picture.clear();picture.putParcelable(android.app.Notification.EXTRA_LARGE_ICON,sample);
            check(CaptureService.previewBitmap(c,picture)==null,"Generic contact or application icon is not a media preview");
            sample.recycle();



            JSONArray records = new JSONArray().put(record);

            check(
                History.restoreRows(c, records) == 1,
                "Synthetic record"
            );

            try(android.database.Cursor cur=History.get(c).getReadableDatabase().rawQuery(
                "SELECT topic,sender,body FROM observations WHERE id=?",new String[]{id})){
                check(cur.moveToFirst() && cur.getString(0).startsWith("v1:") &&
                    cur.getString(1).startsWith("v1:") && cur.getString(2).startsWith("v1:") &&
                    !cur.getString(2).contains(record.getString("body")),"History encrypted at rest");
            }
            JSONArray found=History.search(c,"Mensaje ficticio de laboratorio","com.msgbackup.fixture",now-1000,History.POST,false,0);
            boolean foundId=false;
            for(int j=0;j<found.length();j++)if(id.equals(found.getJSONObject(j).getString("id")))foundId=true;
            check(foundId,"Encrypted history search");
            String cipher=Vault.text(c,"Texto sintético","qa:one");
            check("Texto sintético".equals(Vault.reveal(c,cipher,"qa:one")),"Keystore round trip");
            boolean wrongDomain=false;
            try{Vault.reveal(c,cipher,"qa:two");}catch(IllegalStateException expected){wrongDomain=true;}
            check(wrongDomain,"AAD mismatch rejected");
            ReadMemo memo=new ReadMemo();memo.start();
            ReadMemo.Session reader=memo.session();
            check("Texto sintético".equals(reader.reveal(c,cipher,"qa:one"))&&memo.size()>0,"Authenticated foreground memo");
            int memoBytes=memo.size();
            check("Texto sintético".equals(reader.reveal(c,cipher,"qa:one"))&&memoBytes==memo.size(),"Repeated authenticated read");
            boolean rejectedMemo=false;
            try{reader.reveal(c,cipher,"qa:two");}catch(IllegalStateException expected){rejectedMemo=true;}
            check(rejectedMemo,"Memo does not bypass AAD");
            String alternate=Vault.text(c,"Texto alternativo","qa:one");
            check("Texto alternativo".equals(reader.reveal(c,alternate,"qa:one")),"Memo binds exact ciphertext");
            ConversationScreen.Page<String> snap=new ConversationScreen.Page<>(java.util.Collections.singletonList("QA"),false,LocalEvents.version(),now,12);
            check(snap.fresh(now)&&!snap.fresh(now+1),"Snapshot respects retention");
            LocalEvents.changed();
            check(!snap.fresh(now),"Mutation invalidates snapshot");
            memo.session();
            check(memo.size()==0,"Mutation clears memo on next session");
            reader.reveal(c,cipher,"qa:one");
            check(memo.size()==0,"Old session cannot repopulate cache");
            ReadMemo.Session live=memo.session();live.reveal(c,cipher,"qa:one");memo.stop();live.reveal(c,cipher,"qa:one");
            check(memo.size()==0,"Paused cache cannot be repopulated");
            memo.start();
            JSONArray memoRows=History.chatRows(c,record.getString("pkg"),record.getString("topic"),12,memo.session());
            boolean sameRow=false;
            for(int k=0;k<memoRows.length();k++)if(id.equals(memoRows.getJSONObject(k).getString("id")))sameRow=record.getString("body").equals(memoRows.getJSONObject(k).getString("body"));
            check(sameRow,"Memo-backed chat query returns original content");
            memo.stop();
            // Append-only changes preserve the authenticated memo but invalidate page snapshots.
            memo.start();
            ReadMemo.Session appendReader=memo.session();appendReader.reveal(c,cipher,"qa:one");
            long beforeAppend=LocalEvents.version();int bytesBeforeAppend=memo.size();
            LocalEvents.appended("com.msgbackup.fixture","QA");
            check(LocalEvents.version()>beforeAppend&&memo.session().reveal(c,cipher,"qa:one").equals("Texto sintético")
                &&memo.size()==bytesBeforeAppend,"Append preserves immutable read cache");
            memo.stop();
            check(!ConversationScreen.isVisibleKind(History.REMOVE)&&!ConversationScreen.isVisibleKind(History.GROUP)
                &&ConversationScreen.isVisibleKind(History.POST)&&ConversationScreen.isVisibleKind(History.MESSAGE),"Technical records excluded from chat UI");
            String withdrawnId=UUID.randomUUID().toString();
            JSONObject withdrawn=new JSONObject(record.toString()).put("id",withdrawnId).put("kind",History.REMOVE)
                .put("body","").put("sender","").put("sent",0).put("linked",1);
            try{
                check(History.restoreRows(c,new JSONArray().put(withdrawn))==1,"Synthetic withdrawal preserved");
                JSONArray rawChat=History.chatRows(c,record.getString("pkg"),record.getString("topic"),200);
                JSONArray visibleChat=History.visibleChatRows(c,record.getString("pkg"),record.getString("topic"),200,null);
                boolean rawWithdrawal=false,visibleWithdrawal=false,visibleOriginal=false;
                for(int i=0;i<rawChat.length();i++)if(withdrawnId.equals(rawChat.getJSONObject(i).optString("id")))rawWithdrawal=true;
                for(int i=0;i<visibleChat.length();i++){
                    JSONObject item=visibleChat.getJSONObject(i);
                    if(withdrawnId.equals(item.optString("id")))visibleWithdrawal=true;
                    if(id.equals(item.optString("id")))visibleOriginal=true;
                }
                check(rawWithdrawal&&!visibleWithdrawal&&visibleOriginal,"Withdrawal never replaces visible message");
                check(!ChatLabels.has(c,id,"deleted"),"Withdrawal is not deletion confirmation");
            }finally{History.delete(c,withdrawnId);}
            stressSql();

            try(android.database.sqlite.SQLiteDatabase legacy=android.database.sqlite.SQLiteDatabase.create(null)){
                legacy.execSQL("CREATE TABLE observations(id TEXT PRIMARY KEY,stream TEXT NOT NULL,pkg TEXT NOT NULL,source TEXT NOT NULL,topic TEXT NOT NULL,sender TEXT NOT NULL,body TEXT NOT NULL,kind TEXT NOT NULL,at INTEGER NOT NULL,sent INTEGER NOT NULL,linked INTEGER NOT NULL)");
                legacy.insertOrThrow("observations",null,History.validate(record));
                History.get(c).onUpgrade(legacy,1,3);
                try(android.database.Cursor cur=legacy.rawQuery("SELECT body FROM observations WHERE id=?",new String[]{id})){
                    check(cur.moveToFirst()&&record.getString("body").equals(Vault.reveal(c,cur.getString(0),"history:"+id+":body")),"Legacy history migration");
                }
            }

            try(android.database.sqlite.SQLiteDatabase legacy=android.database.sqlite.SQLiteDatabase.create(null)){
                legacy.execSQL("CREATE TABLE observations(id TEXT PRIMARY KEY,stream TEXT NOT NULL,pkg TEXT NOT NULL,source TEXT NOT NULL,topic TEXT NOT NULL,sender TEXT NOT NULL,body TEXT NOT NULL,kind TEXT NOT NULL,at INTEGER NOT NULL,sent INTEGER NOT NULL,linked INTEGER NOT NULL)");
                android.content.ContentValues old=History.validate(record);
                for(String field:new String[]{"topic","sender","body"})
                    old.put(field,Vault.text(c,record.getString(field),"history:"+id+":"+field));
                String oldBody=old.getAsString("body");
                legacy.insertOrThrow("observations",null,old);
                History.get(c).onUpgrade(legacy,2,3);
                try(android.database.Cursor cur=legacy.rawQuery("SELECT body,chat_key FROM observations WHERE id=?",new String[]{id})){
                    check(cur.moveToFirst()&&oldBody.equals(cur.getString(0)),"V2 migration preserves ciphertext");
                    check(cur.getString(1).length()==44&&!cur.getString(1).contains(record.getString("topic")),"V2 migration creates opaque chat key");
                }
                try(android.database.Cursor cur=legacy.rawQuery("SELECT wrapped FROM chat_index_meta",null)){
                    check(cur.moveToFirst()&&cur.getString(0).length()>44,"Index key wrapped by Vault");
                }
            }

            byte[] data = (
                "Synthetic QA document " + UUID.randomUUID()
            ).getBytes(StandardCharsets.UTF_8);

            hash = media.importStream(
                new ByteArrayInputStream(data),
                "QA-document.txt",
                "text/plain",
                false,
                now,
                true
            );

            check(
                media.get(hash) != null,
                "Media import"
            );

              try(android.database.sqlite.SQLiteDatabase raw=android.database.sqlite.SQLiteDatabase.openDatabase(
                c.getDatabasePath("media.db").getPath(),null,android.database.sqlite.SQLiteDatabase.OPEN_READONLY);
                android.database.Cursor cur=raw.rawQuery("SELECT name FROM items WHERE sha256=?",new String[]{hash})){
                check(cur.moveToFirst()&&cur.getString(0).startsWith("v1:")&&!cur.getString(0).contains("QA-document.txt"),"Media name encrypted");
            }
            try(DataInputStream raw=new DataInputStream(new FileInputStream(media.file(hash)))){
                check(raw.readInt()==MediaVault.MAGIC,"Encrypted media format");
            }
            File legacyFile=new File(media.file(hash).getParentFile(),hash);
            if(!media.file(hash).delete())throw new IOException("Synthetic encrypted file cleanup");
            try(OutputStream out=new FileOutputStream(legacyFile)){out.write(data);}
            try(InputStream in=media.openRead(hash);ByteArrayOutputStream out=new ByteArrayOutputStream()){
                Backup.digest(in,out,data.length);
                check(in.read()==-1 && Arrays.equals(data,out.toByteArray()) && !legacyFile.exists(),"Legacy media migration");
            }
            File altered=File.createTempFile("qa-tamper-",".tmp",c.getCacheDir());
            try{
                java.nio.file.Files.copy(media.file(hash).toPath(),altered.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                try(RandomAccessFile rw=new RandomAccessFile(altered,"rw")){
                    rw.seek(rw.length()-1);int value=rw.read();rw.seek(rw.length()-1);rw.write(value^1);
                }
                boolean rejected=false;
                try(InputStream in=MediaVault.open(c,altered,hash,data.length)){while(in.read()!=-1){}}
                catch(IOException expected){rejected=true;}
                check(rejected,"Altered media rejected");
            }finally{altered.delete();}
            try(android.os.ParcelFileDescriptor fd=c.getContentResolver().openFileDescriptor(MediaProvider.uri(c,hash),"r")){
                if(fd==null)throw new IOException("Provider descriptor missing");
                // Duplicate so the outer descriptor remains independently managed.
                try(InputStream in=new android.os.ParcelFileDescriptor.AutoCloseInputStream(android.os.ParcelFileDescriptor.dup(fd.getFileDescriptor()));
                    ByteArrayOutputStream out=new ByteArrayOutputStream()){
                    Backup.digest(in,out,data.length);
                    check(in.read()==-1 && Arrays.equals(data,out.toByteArray()),"Provider readable descriptor");
                }
            }

            ChatLinks.add(c,id,hash,true);
            Media.Catalog displayCatalog=media.catalog(false,"QA-document");
            boolean shownCopy=false;
            for(Media.Item copy:displayCatalog.items)if(copy.hash.equals(hash))shownCopy=true;
            check(shownCopy&&displayCatalog.unreadable==0,"Display catalogue has the imported copy");
            boolean wronglyInStatus=false;
            for(Media.Item copy:media.catalog(true,"QA-document").items)if(copy.hash.equals(hash))wronglyInStatus=true;
            check(!wronglyInStatus,"Status catalogue excludes ordinary documents");
            check(Boolean.TRUE.equals(ChatLinks.get(c,id).get(hash)),"Manual conversation attachment");
            ChatLinks.addFolder(c,id,hash);
            check(ChatLinks.folder(c,id,hash)&&ChatLinks.linkedHashes(c).contains(hash)&&Boolean.FALSE.equals(ChatLinks.get(c,id).get(hash)),"Automatic folder association provenance");

            JSONArray chat=History.chatRows(c,"com.msgbackup.fixture","Ensayo de copia local",100);
            boolean inChat=false;
            for(int j=0;j<chat.length();j++)if(id.equals(chat.getJSONObject(j).getString("id")))inChat=true;
            check(inChat,"Conversation query");
            boolean listed=false;JSONArray conversations=History.chatList(c);
            for(int j=0;j<conversations.length();j++)if("Ensayo de copia local".equals(conversations.getJSONObject(j).getString("topic")))listed=true;
            check(listed,"Conversation list");
            check(!ConversationNotice.visible("com.whatsapp","com.whatsapp","",History.POST)
                &&!ConversationNotice.visible("com.whatsapp.w4b"," ","",History.POST),"Source without conversation is hidden");
            check(!ConversationNotice.visible("com.whatsapp","WhatsApp","Sending video to QA",History.POST)
                &&!ConversationNotice.visible("com.whatsapp","WhatsApp","Enviando un archivo a QA",History.UPDATE),"Technical transfers in both languages");
            check(!ConversationNotice.visible("com.whatsapp","WhatsApp","Checking for new messages",History.POST)
                &&!ConversationNotice.visible("com.whatsapp","WhatsApp","",History.POST),"Technical service or blank notice");
            check(ConversationNotice.visible("com.whatsapp","Contacto QA","Sending video to QA",History.POST)
                &&ConversationNotice.visible("com.whatsapp","WhatsApp","Sending video to QA",History.MESSAGE),"Real conversation content is not filtered");
            check(ConversationNotice.visible("com.whatsapp","WhatsApp","Hola equipo",History.POST)
                &&ConversationNotice.visible("com.msgbackup.fixture","WhatsApp","Sending video to QA",History.POST),"Genuine branded conversation and other source retained");
            String blankId=UUID.randomUUID().toString(), transferId=UUID.randomUUID().toString(), genuineId=UUID.randomUUID().toString();
            try{
                JSONObject blank=new JSONObject(record.toString()).put("id",blankId).put("pkg","com.whatsapp")
                    .put("topic","com.whatsapp").put("sender","").put("body","");
                JSONObject transfer=new JSONObject(blank.toString()).put("id",transferId)
                    .put("topic","WhatsApp").put("body","Sending video to QA");
                JSONObject genuine=new JSONObject(transfer.toString()).put("id",genuineId)
                    .put("sender","Contacto QA").put("body","Hola equipo").put("kind",History.MESSAGE).put("at",now-1000);
                check(History.restoreRows(c,new JSONArray().put(blank).put(transfer).put(genuine))==3,"Legacy notices restored unchanged");
                JSONArray cleanList=History.chatList(c,200);
                boolean badNotice=false, goodChat=false;
                for(int j=0;j<cleanList.length();j++){
                    String listedId=cleanList.getJSONObject(j).getString("id");
                    badNotice|=blankId.equals(listedId)||transferId.equals(listedId);
                    goodChat|=genuineId.equals(listedId);
                }
                check(!badNotice&&goodChat,"Legacy technical chats hidden; genuine prior chat recovered");
                JSONArray cleanRows=History.visibleChatRows(c,"com.whatsapp","WhatsApp",20,null);
                boolean badRow=false, goodRow=false;
                for(int j=0;j<cleanRows.length();j++){
                    String rowId=cleanRows.getJSONObject(j).getString("id");
                    badRow|=transferId.equals(rowId);goodRow|=genuineId.equals(rowId);
                }
                check(!badRow&&goodRow&&History.visibleChatRows(c,"com.whatsapp","com.whatsapp",20,null).length()==0,"Conversation rows filtered");
                check(History.contains(c,blankId)&&History.contains(c,transferId)&&History.contains(c,genuineId),"Filtering never deletes existing records");
            }finally{History.delete(c,blankId);History.delete(c,transferId);History.delete(c,genuineId);}
            ChatLabels.set(c,id,"deleted",true);
            check(ChatLabels.has(c,id,"deleted"),"User-confirmed deletion");
            ChatLabels.set(c,id,"edited",true);
            check(ChatLabels.has(c,id,"edited")&&ChatLabels.has(c,id,"deleted"),"Independent confirmation marks");
            ChatLabels.set(c,id,"deleted",false);
            check(!ChatLabels.has(c,id,"deleted")&&ChatLabels.has(c,id,"edited"),"Remove a confirmation");
            ChatLabels.remove(c,id);
            check(!ChatLabels.has(c,id,"edited"),"Confirmation cleanup");
            ChatLinks.remove(c,id);
            check(ChatLinks.get(c,id).isEmpty(),"Conversation link cleanup");

            String temporaryId=UUID.randomUUID().toString(), neighborId=UUID.randomUUID().toString();
            String isolatedTopic="Ensayo aislado "+UUID.randomUUID().toString().replaceAll("[0-9-]","x");
            try{
                JSONObject temporary=new JSONObject(record.toString()).put("id",temporaryId).put("topic",isolatedTopic);
                JSONObject neighbor=new JSONObject(record.toString()).put("id",neighborId).put("topic",isolatedTopic+" vecino");
                History.restoreRows(c,new JSONArray().put(temporary).put(neighbor));
                try(android.database.Cursor cur=History.get(c).getReadableDatabase().rawQuery("SELECT COUNT(DISTINCT chat_key) FROM observations WHERE id IN (?,?)",new String[]{temporaryId,neighborId})){
                    check(cur.moveToFirst()&&cur.getInt(0)==2,"Distinct conversations use distinct keys");
                }
                ChatLinks.add(c,temporaryId,hash,true);
                check(History.deleteChat(c,"com.msgbackup.fixture",isolatedTopic)==1&&!History.contains(c,temporaryId),
                    "Delete selected conversation");
                check(History.contains(c,neighborId)&&History.contains(c,id),"Other conversations retained");
                check(ChatLinks.get(c,temporaryId).isEmpty()&&media.get(hash)!=null,"Chat links removed; library retained");
            }finally{History.delete(c,temporaryId);History.delete(c,neighborId);}

            String repeated = media.importStream(
                new ByteArrayInputStream(data),
                "QA-document.txt",
                "text/plain",
                false,
                now,
                true
            );

            check(
                hash.equals(repeated),
                "Duplicate import"
            );

            JSONArray files = new JSONArray()
                .put(media.get(hash).json());

            exportDir = Backup.scratch(c);

            File payload = Backup.pack(
                c, exportDir, records, files
            );

            check(
                payload.length() > 0,
                "Backup payload"
            );

            ByteArrayOutputStream encrypted =
                new ByteArrayOutputStream();

            try (InputStream in = new FileInputStream(payload)) {

                BackupCipher.encrypt(
                    in, encrypted, password
                );
            }

            byte[] envelope = encrypted.toByteArray();

            check(
                envelope.length > 0,
                "Encrypted backup"
            );

            boolean wrongRejected = false;

            try {
                BackupCipher.decrypt(
                    new ByteArrayInputStream(envelope),
                    new ByteArrayOutputStream(),
                    "incorrect-password".toCharArray()
                );
            }
            catch (GeneralSecurityException | IOException expected) {
                wrongRejected = true;
            }

            check(
                wrongRejected,
                "Incorrect password rejected"
            );

            // Remove ONLY the synthetic entries created above.
            History.delete(c, id);
            media.delete(hash);

            check(
                media.get(hash) == null,
                "Synthetic media cleanup"
            );

            restoreDir = Backup.scratch(c);

            File restored = new File(
                restoreDir, "payload"
            );

            try (OutputStream out = new FileOutputStream(restored)) {

                BackupCipher.decrypt(
                    new ByteArrayInputStream(envelope),
                    out,
                    password
                );
            }

            int[] counts = Backup.unpack(
                c, restored, restoreDir
            );

            check(
                counts[0] == 1 && counts[1] == 1,
                "Restore new entries"
            );

            ByteArrayOutputStream restoredContent =
                new ByteArrayOutputStream();

            try (InputStream in = media.openRead(hash)) {

                Backup.digest(
                    in, restoredContent, data.length
                );
            }

            check(
                Arrays.equals(
                    data, restoredContent.toByteArray()
                ),
                "Restored content integrity"
            );

            check(
                media.get(hash).favorite,
                "Favorite metadata preserved"
            );

            duplicateDir = Backup.scratch(c);

            int[] duplicate = Backup.unpack(
                c, restored, duplicateDir
            );

            check(
                duplicate[0] == 0 && duplicate[1] == 0,
                "Duplicate restore rejected"
            );

            boolean duplicateRejected = false;

            try {
                History.validateRows(
                    new JSONArray().put(record).put(record)
                );
            }
            catch (JSONException expected) {
                duplicateRejected = true;
            }

            check(
                duplicateRejected,
                "Duplicate record validation"
            );

            JSONObject sensitive = new JSONObject(
                record.toString()
            );

            sensitive.put("id", sensitiveId);
            sensitive.put("body", "password synthetic example");

            check(
                History.restoreRows(
                    c, new JSONArray().put(sensitive)
                ) == 0,
                "Sensitive content excluded"
            );

            result.putString(
                "stream",
                "\nMSGBACKUP_QA_OK: " + passed + " checks\n" + stressSummary
            );

        } catch (Throwable e) {

            result.putString(
                "stream",
                "\nMSGBACKUP_QA_FAILED: " +
                e.getClass().getSimpleName() +
                " - " + e.getMessage() + "\n"
            );

            try {
                History.delete(c, id);
                History.delete(c, sensitiveId);
                if (hash != null) media.delete(hash);
            } catch (Exception ignored) {}

            if (exportDir != null) Backup.clean(exportDir);
            if (restoreDir != null) Backup.clean(restoreDir);
            if (duplicateDir != null) Backup.clean(duplicateDir);

            Arrays.fill(password, '\0');

            finish(Activity.RESULT_CANCELED, result);
            return;
        }

        try {
            History.delete(c, id);
            History.delete(c, sensitiveId);

            if (hash != null) {
                media.delete(hash);
            }
        } catch (Exception e) {

            result.putString(
                "stream",
                "\nMSGBACKUP_QA_FAILED: cleanup\n"
            );
        }

        if (exportDir != null) Backup.clean(exportDir);
        if (restoreDir != null) Backup.clean(restoreDir);
        if (duplicateDir != null) Backup.clean(duplicateDir);

        Arrays.fill(password, '\0');

        finish(
            result.getString("stream").contains("FAILED")
                ? Activity.RESULT_CANCELED
                : Activity.RESULT_OK,
            result
        );
    }
}