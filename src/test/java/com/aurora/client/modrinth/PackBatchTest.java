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
        for (String invalid : List.of(newer.replace("2026", "2024"), newer.replace("abc", "def"),
                newer.replace("release", "beta"), newer.replace("cdn.modrinth.com", "example.invalid"))) {
            assertTrue(ModrinthApi.selectUpdates(hashes, installed,
                    JsonParser.parseString(invalid).getAsJsonObject()).isEmpty());
        }
    }
}
