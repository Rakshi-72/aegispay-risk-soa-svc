package com.aegispay.services.risk;

import com.aegispay.sdk.testing.AegisArchRules;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

class RiskArchitectureTest {

    @Test
    void enforcesSoaZeroKafkaAndHexagonalBoundaries() {
        var classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.aegispay.services.risk");

        AegisArchRules.domainMustBeFrameworkFree("com.aegispay.services.risk.domain..").check(classes);
        AegisArchRules.soaServiceMustNotUseKafka("com.aegispay.services.risk..").check(classes);
        AegisArchRules.noRawMongoCollectionOutsidePersistenceSdk().check(classes);
        AegisArchRules.noThreadLocalInServices().check(classes);
        AegisArchRules.noStdoutOrStderrLogging().check(classes);
    }
}
