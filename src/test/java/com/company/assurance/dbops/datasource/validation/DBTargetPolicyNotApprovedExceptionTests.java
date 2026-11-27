package com.company.assurance.dbops.datasource.validation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class DBTargetPolicyNotApprovedExceptionTests {

    @Test
    void defaultConstructorUsesUnspecifiedReason() {

        var exception = new DBTargetPolicyNotApprovedException();

        assertEquals(TargetApprovalRejectionReason.UNSPECIFIED, exception.getReason());

        assertEquals("Data source target policy mismatches with this JDBC URL", exception.getMessage());
    }

    @ParameterizedTest
    @EnumSource(TargetApprovalRejectionReason.class)
    void rejectionReasonDoesNotChangePublicMessage(TargetApprovalRejectionReason reason) {

        var exception = new DBTargetPolicyNotApprovedException(reason);

        assertEquals(reason, exception.getReason());

        assertEquals("Data source target policy mismatches with this JDBC URL", exception.getMessage());
    }

    @Test
    void nullRejectionReasonIsRejected() {

        assertThrows(NullPointerException.class, () -> new DBTargetPolicyNotApprovedException(null));
    }
}
