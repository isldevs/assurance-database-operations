package com.company.assurance.dbops.datasource.validation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class OperationalDataSourceNotAllowedExceptionTests {

    @Test
    void defaultConstructorUsesUnspecifiedReason() {

        var exception = new OperationalDataSourceNotAllowedException();

        assertEquals(OperationalDataSourcePolicyRejectionReason.UNSPECIFIED, exception.getReason());

        assertEquals("Data source target policy mismatches with this JDBC URL", exception.getMessage());
    }

    @ParameterizedTest
    @EnumSource(OperationalDataSourcePolicyRejectionReason.class)
    void rejectionReasonDoesNotChangePublicMessage(OperationalDataSourcePolicyRejectionReason reason) {

        var exception = new OperationalDataSourceNotAllowedException(reason);

        assertEquals(reason, exception.getReason());

        assertEquals("Data source target policy mismatches with this JDBC URL", exception.getMessage());
    }

    @Test
    void nullRejectionReasonIsRejected() {

        assertThrows(NullPointerException.class, () -> new OperationalDataSourceNotAllowedException(null));
    }
}
