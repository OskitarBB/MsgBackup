package com.msgbackup.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Local key, separate from passwords used for portable MBK backups. */
final class Vault {
    private static final String ALIAS="msgbackup-local-v1";
    private static SecretKey cached;
    private Vault(){}
    private static synchronized SecretKey key(Context c) throws Exception {
        if(cached!=null)return cached;
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SharedPreferences state=c.getSharedPreferences("local_vault",Context.MODE_PRIVATE);
        if(!store.containsAlias(ALIAS)){
            if(state.getBoolean("initialized",false))throw new IllegalStateException("Clave local no disponible");
            KeyGenerator gen=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
            gen.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build());
            gen.generateKey();
        }
        Object found=store.getKey(ALIAS,null);
        if(!(found instanceof SecretKey))throw new IllegalStateException("Clave local no disponible");
        if(!state.getBoolean("initialized",false) && !state.edit().putBoolean("initialized",true).commit())
            throw new IllegalStateException("No se pudo registrar la clave");
        cached=(SecretKey)found;return cached;
    }
    static byte[] seal(Context c,byte[] plain,String domain) throws Exception {
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,key(c));
        cipher.updateAAD(domain.getBytes(StandardCharsets.UTF_8));
        byte[] iv=cipher.getIV(), encrypted=cipher.doFinal(plain);
        if(iv.length!=12)throw new IllegalStateException("IV incompatible");
        byte[] value=Arrays.copyOf(iv,iv.length+encrypted.length);
        System.arraycopy(encrypted,0,value,iv.length,encrypted.length);
        return value;
    }
    static byte[] open(Context c,byte[] sealed,String domain) throws Exception {
        if(sealed.length<28)throw new IllegalArgumentException("Contenido local incompleto");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,key(c),new GCMParameterSpec(128,sealed,0,12));
        cipher.updateAAD(domain.getBytes(StandardCharsets.UTF_8));
        return cipher.doFinal(sealed,12,sealed.length-12);
    }
    static String text(Context c,String plain,String domain){
        try{return "v1:"+Base64.encodeToString(seal(c,plain.getBytes(StandardCharsets.UTF_8),domain),Base64.NO_WRAP);}
        catch(Exception e){throw new IllegalStateException("No se pudo proteger el dato local",e);}
    }
    static String reveal(Context c,String value,String domain){
        try{
            if(!value.startsWith("v1:"))throw new IllegalStateException("Formato local incompatible");
            return new String(open(c,Base64.decode(value.substring(3),Base64.NO_WRAP),domain),StandardCharsets.UTF_8);
        }catch(Exception e){throw new IllegalStateException("No se pudo abrir el dato local",e);}
    }
}
