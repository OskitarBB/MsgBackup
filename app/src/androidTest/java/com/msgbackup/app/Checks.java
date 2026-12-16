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

            JSONArray records = new JSONArray().put(record);

            check(
                History.restoreRows(c, records) == 1,
                "Synthetic record"
            );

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

            try (InputStream in = new FileInputStream(media.file(hash))) {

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
                "\nMSGBACKUP_QA_OK: " + passed + " checks\n"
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