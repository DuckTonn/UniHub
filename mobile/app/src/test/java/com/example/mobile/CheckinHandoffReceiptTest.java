package com.example.mobile;

import com.example.mobile.data.remote.dto.CheckinHandoffReceipt;
import com.google.gson.Gson;
import org.junit.Test;
import java.util.Set;

import static org.junit.Assert.*;

public class CheckinHandoffReceiptTest {
    private final Gson json = new Gson();

    @Test
    public void onlyExplicitRevocationCanStartHandoff() {
        assertTrue(CheckinHandoffReceipt.isRevokedError("{\"code\":\"WORKSHOP_STAFF_REVOKED\"}"));
        assertFalse(CheckinHandoffReceipt.isRevokedError("{\"code\":\"WORKSHOP_STAFF_UNASSIGNED\"}"));
        assertFalse(CheckinHandoffReceipt.isRevokedError("{\"code\":null}"));
        assertFalse(CheckinHandoffReceipt.isRevokedError("not-json"));
    }

    @Test
    public void pendingRejectedAndMalformedApprovalsDoNotAcknowledgeLocalScans() {
        for (String state : new String[]{"PENDING", "REJECTED", "APPROVED"}) {
            var receipt = json.fromJson("{\"id\":4,\"status\":\"" + state + "\"}", CheckinHandoffReceipt.class);
            assertThrows(IllegalArgumentException.class, receipt::approvedResult);
        }
    }

    @Test
    public void approvalAcknowledgesOnlyAcceptedOrDuplicateQrCodes() {
        var receipt = json.fromJson("{\"id\":4,\"status\":\"APPROVED\",\"result\":{\"totalReceived\":3,\"successCount\":1,"
                + "\"duplicateCount\":1,\"failedCount\":1,\"failures\":[{\"qrCode\":\"rejected\"}]}}",
                CheckinHandoffReceipt.class);
        assertEquals(Set.of("recorded", "duplicate"),
                receipt.approvedResult().acknowledgedCodes(Set.of("recorded", "duplicate", "rejected")));
    }
}
