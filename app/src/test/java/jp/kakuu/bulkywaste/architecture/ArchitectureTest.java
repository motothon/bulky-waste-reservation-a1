package jp.kakuu.bulkywaste.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.AccessTarget;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import java.util.List;
import java.util.Set;
import jp.kakuu.bulkywaste.infrastructure.time.ClockConfig;

@AnalyzeClasses(packages = "jp.kakuu.bulkywaste", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    /** 規則そのものの試験: 見本の禁止の書き方はすべて検出し、Clock を使う書き方は検出しない。 */
    @org.junit.jupiter.api.Test
    void 現在日時の直接取得の規則は禁止の書き方をすべて見つけ_Clockを使う書き方は見逃す() {
        var importer = new com.tngtech.archunit.core.importer.ClassFileImporter();
        var forbidden = NO_DIRECT_NOW.evaluate(importer.importClasses(NowProbe.Forbidden.class));
        var allowed = NO_DIRECT_NOW.evaluate(importer.importClasses(NowProbe.Allowed.class));

        org.assertj.core.api.Assertions.assertThat(forbidden.getFailureReport().getDetails())
                .hasSize(14)
                .anyMatch(d -> d.contains("LocalDate.now(java.time.ZoneId)"))
                .anyMatch(d -> d.contains("references method <java.time.Instant.now()>"))
                .anyMatch(d -> d.contains("InstantSource.system()"))
                .anyMatch(d -> d.contains("Calendar.getInstance()"))
                .anyMatch(d -> d.contains("JapaneseDate.now()"))
                .anyMatch(d -> d.contains("Chronology.dateNow()"));
        org.assertj.core.api.Assertions.assertThat(allowed.hasViolation()).isFalse();
    }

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

    /** java.time の now(...) を持つ型。now(Clock) だけは注入された時計を使うので許す。 */
    private static final Set<String> NOW_OWNERS = Set.of(
            "java.time.Instant", "java.time.LocalDate", "java.time.LocalDateTime", "java.time.LocalTime",
            "java.time.OffsetDateTime", "java.time.OffsetTime", "java.time.ZonedDateTime", "java.time.Year",
            "java.time.YearMonth", "java.time.MonthDay");

    /** システムの時計を直接読む呼び出し・メソッド参照・コンストラクタ。 */
    static final DescribedPredicate<JavaAccess<?>> READS_SYSTEM_TIME = new DescribedPredicate<>("reads the system time directly") {
        @Override
        public boolean test(JavaAccess<?> access) {
            AccessTarget target = access.getTarget();
            String owner = target.getOwner().getName();
            String name = target.getName();
            List<String> params = target instanceof AccessTarget.CodeUnitAccessTarget unit
                    ? unit.getRawParameterTypes().stream().map(JavaClass::getName).toList()
                    : List.of();
            if (NOW_OWNERS.contains(owner) && name.equals("now")) {
                return !params.equals(List.of("java.time.Clock"));
            }
            // 和暦などの暦（JapaneseDate.now()、Chronology.dateNow() など）も Clock を渡す形だけ許す。
            if (owner.startsWith("java.time.chrono.") && (name.equals("now") || name.equals("dateNow"))) {
                return !params.equals(List.of("java.time.Clock"));
            }
            return switch (owner) {
                case "java.time.Clock" -> Set.of("systemUTC", "systemDefaultZone", "system", "tickMillis", "tickSeconds", "tickMinutes")
                        .contains(name);
                case "java.time.InstantSource" -> name.equals("system");
                case "java.lang.System" -> name.equals("currentTimeMillis");
                case "java.util.Calendar" -> name.equals("getInstance");
                case "java.util.Date", "java.util.GregorianCalendar" -> name.equals("<init>") && params.isEmpty();
                default -> false;
            };
        }
    };

    /** 現在日時は注入された Clock からだけ取る。直接の取得は ClockConfig（差し替え口）だけに許す。 */
    @ArchTest
    static final ArchRule NO_DIRECT_NOW = noClasses().that().doNotHaveFullyQualifiedName(ClockConfig.class.getName())
            .should().accessTargetWhere(READS_SYSTEM_TIME)
            .because("試験とローカル起動で日時を指定できるよう、今の日時は 1 か所（ClockConfig）から取る");
}
