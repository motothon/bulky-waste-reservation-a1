package jp.kakuu.bulkywaste.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import jp.kakuu.bulkywaste.infrastructure.time.ClockConfig;

@AnalyzeClasses(packages = "jp.kakuu.bulkywaste", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    /** 業務の決まり（domain）は画面・DB・フレームワークに依存しない。 */
    @ArchTest
    static final ArchRule DOMAIN_IS_PURE = noClasses().that().resideInAPackage("..domain..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "org.springframework..", "jakarta..", "java.sql..", "org.hibernate..",
                    "..infrastructure..", "..web..", "..application..");

    /** application は web・infrastructure に依存しない（依存の向きは web/infrastructure → application → domain）。 */
    @ArchTest
    static final ArchRule APPLICATION_DOES_NOT_DEPEND_ON_ADAPTERS = noClasses().that().resideInAPackage("..application..")
            .should().dependOnClassesThat().resideInAnyPackage("..infrastructure..", "..web..");

    /** 現在日時は注入された Clock からだけ取る。直接の取得は ClockConfig（差し替え口）だけに許す。 */
    @ArchTest
    static final ArchRule NO_DIRECT_NOW = noClasses().that().doNotHaveFullyQualifiedName(ClockConfig.class.getName())
            .should().callMethod(Instant.class, "now")
            .orShould().callMethod(LocalDate.class, "now")
            .orShould().callMethod(LocalDateTime.class, "now")
            .orShould().callMethod(LocalTime.class, "now")
            .orShould().callMethod(OffsetDateTime.class, "now")
            .orShould().callMethod(ZonedDateTime.class, "now")
            .orShould().callMethod(Clock.class, "systemUTC")
            .orShould().callMethod(Clock.class, "systemDefaultZone")
            .orShould().callMethod(Clock.class, "system", ZoneId.class)
            .orShould().callMethod(System.class, "currentTimeMillis")
            .orShould().callConstructor(java.util.Date.class)
            .because("試験とローカル起動で日時を指定できるよう、今の日時は 1 か所（ClockConfig）から取る");
}
