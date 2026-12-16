package com.msgbackup.app;

import android.app.NotificationManager;
import android.content.*;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.*;
import android.os.Build;
import android.provider.Settings;
import org.json.*;
import java.util.*;
import java.util.regex.Pattern;

/** Immutable observations. A stream identifies one active notification lifetime. */
public final class History extends SQLiteOpenHelper {
    static final long DAY = 86400000L;
    private static final String TABLE = "observations";
    static final String[] COLUMNS = {"id","stream","pkg","source","topic","sender","body","kind","at","sent","linked"};
    static final String POST = "observed", UPDATE = "updated", REMOVE = "removed", GROUP = "summary", MESSAGE = "message";
    private static final Set<String> KINDS = new HashSet<>(Arrays.asList(POST,UPDATE,REMOVE,GROUP,MESSAGE));
    private static final Pattern SECRET = Pattern.compile("(?iu)(?:contrase[ñn]a|password|passcode|passwd|\\bpin\\b|\\botp\\b|token|verification|verificaci[oó]n|autenticaci[oó]n|one.time|security code|two.factor|c[oó]digo|clave|cvv|iban|tarjeta|credit card|recovery phrase|secret key|bearer\\s|://[^\\s/]+:[^\\s/]+@|\\b\\d(?:[ -]?\\d){3,}\\b)");
    static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+");
    private static History instance;

    private History(Context c) { super(c, "observations.db", null, 1); }
    static synchronized History get(Context c) {
        if (instance == null) instance = new History(c.getApplicationContext());
        return instance;
    }
    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE observations(id TEXT PRIMARY KEY,stream TEXT NOT NULL,pkg TEXT NOT NULL,source TEXT NOT NULL,topic TEXT NOT NULL,sender TEXT NOT NULL,body TEXT NOT NULL,kind TEXT NOT NULL,at INTEGER NOT NULL,sent INTEGER NOT NULL,linked INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX stream_idx ON observations(stream,at)");
        db.execSQL("CREATE INDEX time_idx ON observations(at)");
    }
    @Override public void onUpgrade(SQLiteDatabase db,int old,int next) { throw new IllegalStateException("Versión incompatible"); }
    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("capture", Context.MODE_PRIVATE); }
    static Set<String> allowed(Context c) { return new TreeSet<>(prefs(c).getStringSet("apps",Collections.emptySet())); }
    static boolean granted(Context c) {
        ComponentName cn = new ComponentName(c,CaptureService.class);
        if (Build.VERSION.SDK_INT >= 27)
            return c.getSystemService(NotificationManager.class).isNotificationListenerAccessGranted(cn);
        String list = Settings.Secure.getString(c.getContentResolver(),"enabled_notification_listeners");
        if (list != null) for(String s:list.split(":")) if(cn.equals(ComponentName.unflattenFromString(s))) return true;
        return false;
    }
    static boolean excluded(Context c,String... fields) {
        String rules = prefs(c).getString("excluded","");
        for(String line:rules.split("\n")) {
            String rule=line.trim().toLowerCase(Locale.ROOT);
            if(rule.isEmpty()) continue;
            for(String f:fields) if(f.toLowerCase(Locale.ROOT).contains(rule)) return true;
        }
        return false;
    }
    static boolean sensitive(String... fields) {
        for(String f:fields) if(SECRET.matcher(f).find()) return true;
        return false;
    }
    static boolean captureAllowed(Context c,String pkg) {
        return prefs(c).getBoolean("active",false) && !c.getPackageName().equals(pkg)
                && allowed(c).contains(pkg) && granted(c);
    }
    public static String status(Context c) {
        if(!granted(c)) return "Sin acceso a notificaciones";
        if(!prefs(c).getBoolean("active",false)) return "Captura pausada";
        if(allowed(c).isEmpty()) return "Sin aplicaciones seleccionadas";
        if(!CaptureService.visible(c)) return "Indicador de captura deshabilitado";
        return CaptureService.connected ? "Captura activa" : "Esperando conexión con Android";
    }
    static String uuid() { return UUID.randomUUID().toString(); }
    static int days(Context c) { return prefs(c).getInt("days",30); }
    static long cutoff(Context c) { return System.currentTimeMillis()-days(c)*DAY; }
    static void prune(Context c) { get(c).getWritableDatabase().delete(TABLE,"at < ?",new String[]{""+cutoff(c)}); }
    static int[] dashboardCounts(Context c) {
        prune(c);

        int[] counts = new int[3];

        try (Cursor cursor = get(c).getReadableDatabase().rawQuery(
                "SELECT kind, COUNT(*) FROM observations GROUP BY kind",
                null)) {

            while (cursor.moveToNext()) {

                String kind = cursor.getString(0);
                int total = cursor.getInt(1);

                counts[0] += total;

                if (REMOVE.equals(kind)) {
                    counts[1] += total;
                }

                if (UPDATE.equals(kind)) {
                    counts[2] += total;
                }
            }
        }

        return counts;
    }

    public static int count(Context c) {
        prune(c);
        return (int)DatabaseUtils.queryNumEntries(get(c).getReadableDatabase(),TABLE);
    }
    static void observe(Context c,String stream,String pkg,String source,String topic,String sender,String body,String kind,long sent,boolean linked) {
        if(!captureAllowed(c,pkg) || sensitive(topic,sender,body) || excluded(c,topic,sender)) return;
        ContentValues v=new ContentValues();
        v.put("id",uuid()); v.put("stream",stream); v.put("pkg",pkg); v.put("source",source);
        v.put("topic",topic); v.put("sender",sender); v.put("body",body); v.put("kind",kind);
        v.put("at",System.currentTimeMillis()); v.put("sent",Math.max(0,sent)); v.put("linked",linked?1:0);
        get(c).getWritableDatabase().insertOrThrow(TABLE,null,v);
    }
    static JSONArray query(Context c,String clause,String[] args,String limit) throws JSONException {
        prune(c);
        JSONArray rows=new JSONArray();
        try(Cursor cursor=get(c).getReadableDatabase().query(TABLE,COLUMNS,clause,args,null,null,"at DESC, rowid DESC",limit)) {
            while(cursor.moveToNext()) {
                JSONObject r=new JSONObject();
                for(int i=0;i<COLUMNS.length;i++)
                    r.put(COLUMNS[i], i>=8 ? (Object)cursor.getLong(i) : cursor.getString(i));
                rows.put(r);
            }
        }
        return rows;
    }
    static JSONArray queryGroups(Context c,String where,String[] args,int offset) throws JSONException {
        prune(c);
        JSONArray rows=new JSONArray();
        try(Cursor cursor=get(c).getReadableDatabase().query(TABLE,
            new String[]{"pkg","topic","COUNT(*) AS n","MAX(at) AS last"},
            where,args,"pkg,topic",null,"last DESC, pkg, topic","41 OFFSET "+Math.max(0,offset))) {
            while(cursor.moveToNext()) rows.put(new JSONObject().put("pkg",cursor.getString(0))
                .put("topic",cursor.getString(1)).put("n",cursor.getLong(2)).put("at",cursor.getLong(3)));
        }
        return rows;
    }
    public static JSONArray exportRows(Context c) throws JSONException { return query(c,null,null,"5000"); }
    public static String backupLabel(JSONObject row) {
        String title=row.optString("topic");
        return (title.isEmpty()?row.optString("pkg"):title)+" · "+label(row.optString("kind"))+" · "+date(row.optLong("at"));
    }
    static String date(long t) { return java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,java.text.DateFormat.SHORT).format(new Date(t)); }
    static String label(String kind) {
        switch(kind) {
            case UPDATE: return "Notificación actualizada";
            case REMOVE: return "Notificación retirada";
            case GROUP: return "Resumen agrupado";
            case MESSAGE: return "Mensaje observado";
            default: return "Notificación observada";
        }
    }
    static void delete(Context c,String id) { get(c).getWritableDatabase().delete(TABLE,"id=?",new String[]{id}); }
    static void clear(Context c) { get(c).getWritableDatabase().delete(TABLE,null,null); }
    static ContentValues validate(JSONObject r) throws JSONException {
        ContentValues v=new ContentValues();
        int[] limits={36,36,255,32,512,512,4096,16};
        for(int i=0;i<8;i++) {
            Object field=r.get(COLUMNS[i]);
            if(!(field instanceof String) || ((String)field).length()>limits[i]) throw new JSONException("Texto inválido");
            v.put(COLUMNS[i],(String)field);
        }
        try {
            for(String name:new String[]{"id","stream"}) {
                String value=r.getString(name);
                if(!UUID.fromString(value).toString().equals(value)) throw new IllegalArgumentException();
            }
        } catch(IllegalArgumentException e) { throw new JSONException("Identidad inválida"); }
        if(!PACKAGE.matcher(r.getString("pkg")).matches() || !KINDS.contains(r.getString("kind")) || !r.getString("source").matches("-?\\d{1,10}"))
            throw new JSONException("Registro inválido");
        for(int i=8;i<COLUMNS.length;i++) {
            Object number=r.get(COLUMNS[i]);
            if(!(number instanceof Integer || number instanceof Long) || ((Number)number).longValue()<0) throw new JSONException("Número inválido");
            v.put(COLUMNS[i],((Number)number).longValue());
        }
        if(r.getLong("linked")>1 || r.getLong("at")>System.currentTimeMillis()+DAY) throw new JSONException("Metadatos inválidos");
        return v;
    }
    static void validateRows(JSONArray rows) throws JSONException {
        if (rows.length() > 5000) {
            throw new JSONException("Demasiados registros");
        }

        Set<String> ids = new HashSet<>();

        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            validate(row);

            if (!ids.add(row.getString("id"))) {
                throw new JSONException("Registro duplicado");
            }
        }
    }

    public static int restoreRows(Context c,JSONArray rows) throws JSONException {
        if(rows.length()>5000) throw new JSONException("Demasiados registros");
        SQLiteDatabase db=get(c).getWritableDatabase();
        int inserted=0;
        db.beginTransaction();
        try {
            for(int i=0;i<rows.length();i++) {
                JSONObject r=rows.getJSONObject(i);
                ContentValues v=validate(r);
                if(r.getLong("at")<cutoff(c) || sensitive(r.getString("topic"),r.getString("body"),r.getString("sender")) || excluded(c,r.getString("topic"),r.getString("sender"))) continue;
                if(db.insertWithOnConflict(TABLE,null,v,SQLiteDatabase.CONFLICT_IGNORE)!=-1) inserted++;
            }
            db.setTransactionSuccessful();
            return inserted;
        } finally { db.endTransaction(); }
    }
}
