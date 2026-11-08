package com.example.vitiligo.sync

import com.example.vitiligo.data.sync.SyncRules
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** 数据安全回归：工作区隔离、版本冲突保留、下载校验不接受损坏字节。 */
class SyncRulesTest {
    /** 验证不同服务器和账号工作区隔离，相同身份生成稳定名称。 */
    @Test fun workspacesSeparateServersAndAccountsButHaveStableNames() {
        val a = SyncRules.workspace("http://127.0.0.1:8080/api/v1", "alice")
        assertEquals(a, SyncRules.workspace("http://127.0.0.1:8080/api/v1", "alice"))
        assertNotEquals(a, SyncRules.workspace("http://127.0.0.1:8080/api/v1", "bob"))
        assertNotEquals(a, SyncRules.workspace("http://127.0.0.1:9090/api/v1", "alice"))
        assertTrue(a.matches(Regex("[a-f0-9]{64}")))
    }
    /** 验证待发送正文变化后不能沿用旧幂等键重放。 */
    @Test fun changedPendingRequestIsNotReplayedUnderOldKey() {
        assertFalse(SyncRules.sameBody("{\"name\":\"old\"}", "{\"name\":\"new\"}"))
        assertTrue(SyncRules.sameBody("{\"birthDate\":null,\"name\":\"a\"}", "{\"name\":\"a\",\"birthDate\":null}"))
        assertFalse(SyncRules.sameBody("{}", "{\"birthDate\":null}"))
    }
    /** 验证没有事件的同步页仍会推进游标。 */
    @Test fun pageWithNoEventsStillAdvancesCursor() {
        val page = JsonParser.parseString("""{"items":[],"nextCursor":"new","hasMore":false}""").asJsonObject
        assertEquals("new", SyncRules.nextCursor(page))
    }
    /** 验证摘要不匹配的下载文件无法通过完整性校验。 */
    @Test fun digestMismatchNeverPassesDownloadValidation() {
        val file = Files.createTempFile("sync-test", ".bin").toFile()
        try {
            file.writeBytes(byteArrayOf(97, 98, 99))
            SyncRules.verifyFile(file, 3, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
            assertThrows(IllegalArgumentException::class.java) { SyncRules.verifyFile(file, 3, "0".repeat(64)) }
            assertThrows(IllegalArgumentException::class.java) { SyncRules.verifyFile(file, 4, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad") }
        } finally { file.delete() }
    }
    /** 验证同页删除的采集不会因更早的更新事件而下载照片。 */
    @Test fun deletedCaptureDoesNotDownloadItsEarlierUpsertOnSamePage() {
        val changes = listOf(
            JsonParser.parseString("""{"entityType":"CAPTURE","entityId":"c","revision":1,"operation":"UPSERT","payload":{"lesionId":"l"}}""").asJsonObject,
            JsonParser.parseString("""{"entityType":"CAPTURE","entityId":"c","revision":2,"operation":"DELETE","payload":null}""").asJsonObject,
            JsonParser.parseString("""{"entityType":"PATIENT","entityId":"p","revision":2,"operation":"DELETE","payload":null}""").asJsonObject,
            JsonParser.parseString("""{"entityType":"LESION","entityId":"l","revision":2,"operation":"DELETE","payload":null}""").asJsonObject,
        )
        val result = SyncRules.latestChanges(changes)
        assertEquals(3, result.size)
        assertTrue(result.all { it["operation"].asString == "DELETE" })
        assertEquals(2, result.first()["revision"].asInt)
    }
}
