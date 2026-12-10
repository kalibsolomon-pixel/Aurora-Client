package dev.phenomena;

import static dev.phenomena.Sim.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.phenomena.analytics.Aggregate;
import dev.phenomena.analytics.FightAnalytics;
import dev.phenomena.combat.metrics.Statistics;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Critical hits from the server's crit animation, and combos of unanswered confirmed hits. */
class CritsAndCombosTest {
  private static Statistics fight(java.util.function.Consumer<Sim> script) {
    var s = new Sim("unconfigured.test");
    script.accept(s);
    s.tick(60);
    return s.last().statistics();
  }

  @Test
  void critAnimationInTheSameMomentAsAHitIsACrit() {
    var st =
        fight(
            s -> {
              s.hit(1).crit(1.02, "opponent"); // after the hit
              s.crit(2, "opponent").hit(2.01); // before the hit
              s.hit(3); // no animation
              s.hit(4).crit(4.5, "opponent"); // half a second later: not this hit's
            });
    assertEquals(4, st.hits);
    assertEquals(2, st.crits);
  }

  @Test
  void oneAnimationCountsOneCrit() {
    var st = fight(s -> s.hit(1).crit(1.02, "opponent").crit(1.03, "opponent"));
    assertEquals(1, st.crits);
  }

  @Test
  void combosAreUnansweredRunsOfTwoOrMoreHits() {
    var st =
        fight(
            s -> {
              s.hit(1).hit(1.5).hit(2); // 3-hit combo
              s.incoming(2.5); // answered
              s.hit(3); // a single hit is not a combo
              s.incoming(3.5);
              s.hit(4).hit(4.5); // 2-hit combo
            });
    assertEquals(2, st.combos);
    assertEquals(3, st.bestCombo);
  }

  @Test
  void aPauseEndsACombo() {
    var st = fight(s -> s.hit(1).hit(1.5).hit(5).hit(5.5).hit(6));
    assertEquals(2, st.combos);
    assertEquals(3, st.bestCombo);
  }

  @Test
  void aSameTickTradeExtendsNeitherSide() {
    var hitFirst = fight(s -> s.hit(1).hit(1.5).hit(2).incoming(2.02));
    assertEquals(1, hitFirst.combos);
    assertEquals(2, hitFirst.bestCombo, "the traded third hit is taken back");
    var incomingFirst = fight(s -> s.hit(1).incoming(1.5).hit(1.5).hit(2));
    assertEquals(0, incomingFirst.combos, "a traded hit does not start a run");
    assertEquals(0, incomingFirst.bestCombo);
  }

  @Test
  void recordingsWithoutCountsStayUnavailable() {
    var old = new Statistics();
    assertNull(old.crits);
    var counted = fight(s -> s.hit(1).crit(1.02, "opponent").hit(1.5));
    var oldFight = Fixtures.sample();
    oldFight.statistics().crits = oldFight.statistics().combos = oldFight.statistics().bestCombo = null;
    var none = new Aggregate(List.of(oldFight), FightAnalytics::of);
    assertEquals(0, none.critFights);
    assertTrue(Double.isNaN(none.critRate()));
    var total = new Statistics();
    total.add(old);
    assertNull(total.crits, "summing an uncounted recording keeps it unavailable");
    total.add(counted);
    assertEquals(1, total.crits);
    assertEquals(2, total.bestCombo);
  }
}
