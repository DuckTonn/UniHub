package com.example.mobile.data.remote.dto;

import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

public class CheckinHandoffReceipt {
    private long id;
    private String status;
    private CheckinSyncResponse result;

    public long getId() { return id; }
    public String getStatus() { return status; }
    public CheckinSyncResponse approvedResult() {
        if (!"APPROVED".equals(status) || result == null) {
            throw new IllegalArgumentException("Missing approved handoff result");
        }
        return result;
    }

    public static boolean isRevokedError(String body) {
        try {
            var json = new JsonParser().parse(body);
            return json.isJsonObject() && json.getAsJsonObject().has("code")
                    && json.getAsJsonObject().get("code").isJsonPrimitive()
                    && "WORKSHOP_STAFF_REVOKED".equals(json.getAsJsonObject().get("code").getAsString());
        } catch (JsonParseException invalid) {
            return false;
        }
    }
}
