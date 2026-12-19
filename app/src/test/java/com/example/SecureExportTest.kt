package com.example

import com.example.data.vault.Kdf
import com.example.data.vault.SecureExport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SecureExportTest {
    @Test fun roundTripAndWrongPassword() {
        val file = SecureExport.encrypt("{\"notes\":[]}", "correct horse", params = Kdf.Params(64, 1, 1))
        assertTrue(SecureExport.isSecureExport(file))
        assertEquals("argon2id", org.json.JSONObject(file).getString("kdf"))
        assertEquals("{\"notes\":[]}", SecureExport.decrypt(file, "correct horse"))
        assertNull(SecureExport.decrypt(file, "wrong password"))
        assertNull(SecureExport.decrypt("not json", "x"))
    }

    /** A file the web app made: both apps must read each other's backups. */
    @Test fun readsWebExport() {
        val web = """{"mykeepEncrypted":1,"kdf":"PBKDF2WithHmacSHA256","iterations":1000,"salt":"lW/R0BA4DIjVvBi+W0mCFg==","content":"bundle","data":"mkv1:YryNxcpmh9762GQk6OsSrL6YP3TriTGN7txnjW+Nov/Pijyw/RtKZvQUZAgw"}"""
        assertEquals("{\"hello\":\"world\"}", SecureExport.decrypt(web, "web-pass-123"))
    }
}
