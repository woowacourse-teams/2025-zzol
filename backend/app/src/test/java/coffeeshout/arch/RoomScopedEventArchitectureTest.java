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

/**
 * 방에 속한 스트림 이벤트는 {@link RoomScopedEvent}여야 한다(ADR-0041).
 *
 * <p>{@link BaseEvent}로 두면 방을 소유하지 않은 인스턴스도 그 이벤트를 처리한다. 방이 없는 인스턴스에서
 * Consumer가 실패하거나, 방이 남아 있는 인스턴스에서 같은 명령이 두 번 실행된다.</p>
 */
@AnalyzeClasses(packages = "coffeeshout", importOptions = ImportOption.DoNotIncludeTests.class)
public class RoomScopedEventArchitectureTest {

    private static final DescribedPredicate<JavaClass> joinCode를_가진 = new DescribedPredicate<>("joinCode()를 가진") {
        @Override
        public boolean test(JavaClass javaClass) {
            return javaClass.tryGetMethod("joinCode").isPresent();
        }
    };

    // WorkQueueEvent는 컨슈머 그룹으로 소비해 EventDispatcher를 거치지 않는다.
    //
    // SeasonRankUpdatedEvent는 정산을 처리한 인스턴스가 발행하고, 받은 인스턴스는 자기에게 연결된 구독자에게
    // 전달만 한다. 방의 상태를 바꾸지 않아 모든 인스턴스가 받아도 결과가 같다.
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
