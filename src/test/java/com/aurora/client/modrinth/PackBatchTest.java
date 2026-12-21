package com.aurora.client.modrinth;

import com.google.gson.JsonParser;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PackBatchTest {
    @Test void matchByHashAndRejectDowngradesCrossProjectAndBeta() {
        String response = """
                {"old":{"project_id":"abc","version_type":"release","date_published":"2025-01-01T00:00:00Z",
                "files":[{"url":"https://cdn.modrinth.com/sample.zip","hashes":{"sha512":"old"}}]}}
                """;
        var installed = JsonParser.parseString(response).getAsJsonObject();
        var hashes = List.of("missing", "old");
        String newer = response.replace("2025", "2026").replace("sha512\":\"old", "sha512\":\"new");
        assertEquals("new", ModrinthApi.selectUpdates(hashes, installed,
                JsonParser.parseString(newer).getAsJsonObject()).get("old").sha512);
        var latest = JsonParser.parseString(newer).getAsJsonObject();
        var many = new java.util.ArrayList<String>();
        for (int i = 0; i < 60; i++) {
            String key = "broken" + i;
            many.add(key);
            installed.add(key, i % 2 == 0 ? null : installed.get("old").deepCopy());
            latest.add(key, i % 3 == 0 ? null : latest.get("old").deepCopy());
        }
        many.addAll(List.of("old", "old", "badDate"));
        installed.add("badDate", installed.get("old").deepCopy());
        installed.getAsJsonObject("badDate").getAsJsonArray("files").get(0).getAsJsonObject()
                .getAsJsonObject("hashes").addProperty("sha512", "badDate");
        latest.add("badDate", latest.get("old").deepCopy());
        latest.getAsJsonObject("badDate").addProperty("date_published", "");
        assertEquals(List.of("old", "badDate"), ModrinthApi.installedHashes(many, installed));
        assertEquals(java.util.Set.of("old"), ModrinthApi.selectUpdates(many, installed, latest).keySet());
        for (String invalid : List.of(newer.replace("2026", "2024"), newer.replace("abc", "def"),
                newer.replace("release", "beta"), newer.replace("cdn.modrinth.com", "example.invalid"))) {
            assertTrue(ModrinthApi.selectUpdates(hashes, installed,
                    JsonParser.parseString(invalid).getAsJsonObject()).isEmpty());
        }
    }
}
