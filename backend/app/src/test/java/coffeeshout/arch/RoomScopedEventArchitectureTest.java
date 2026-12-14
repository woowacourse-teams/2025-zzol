package coffeeshout.arch;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

import coffeeshout.global.redis.BaseEvent;
import coffeeshout.global.redis.RoomScopedEvent;
import coffeeshout.global.redis.WorkQueueEvent;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

@AnalyzeClasses(packages = "coffeeshout", importOptions = ImportOption.DoNotIncludeTests.class)
public class RoomScopedEventArchitectureTest {

    private static final DescribedPredicate<JavaClass> joinCode를_가진 = new DescribedPredicate<>("joinCode()를 가진") {
        @Override
        public boolean test(JavaClass javaClass) {
            return javaClass.tryGetMethod("joinCode").isPresent();
        }
    };

    @ArchTest
    static final ArchRule joinCode를_가진_스트림_이벤트는_RoomScopedEvent를_구현한다 = classes()
            .that()
            .implement(BaseEvent.class)
            .and(joinCode를_가진)
            .and()
            .doNotImplement(WorkQueueEvent.class)
            .and()
            .doNotHaveSimpleName("SeasonRankUpdatedEvent")
            .should()
            .beAssignableTo(RoomScopedEvent.class)
            .as("joinCode를 가진 스트림 이벤트는 RoomScopedEvent를 구현해야 한다(ADR-0041)");
}
