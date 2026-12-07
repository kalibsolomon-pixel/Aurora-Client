package dev.phenomena;

import static org.junit.jupiter.api.Assertions.*;

import dev.phenomena.config.*;
import org.junit.jupiter.api.Test;

class FoundationTest {
  @Test
  void invalidValuesBounded() {
    var c = new Config();
    c.perfectReachTolerance = Double.NaN;
    c.retention = -1;
    c.inactivitySeconds = 400;
    c.validate();
    assertEquals(0, c.perfectReachTolerance);
    assertEquals(1, c.retention);
    assertEquals(120, c.inactivitySeconds);
  }
}
