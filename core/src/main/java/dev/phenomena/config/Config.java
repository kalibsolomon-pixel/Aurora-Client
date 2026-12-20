package dev.phenomena.config;

/**
 * Pulsar measurement and recording settings. Retired fields from earlier schemas (feedback sounds,
 * chat summaries, HUD layout, combo and timing thresholds) are simply ignored when an older file is
 * read; schema 1 and 2 files still validate.
 */
public final class Config implements Cloneable {

    public Config snapshotCopy() {
      try { return (Config) super.clone(); }
      catch (CloneNotSupportedException impossible) { throw new AssertionError(impossible); }
    }

  public boolean diagnosticCapture = false;
  public static final int SCHEMA = 2;

  public int schemaVersion = SCHEMA;
  public boolean tracking = true, recording = true;

  /**
   * After a fight against a player, or a manual session, ends: offer in chat to save it as a Memory
   * clip. Has an effect only while Memory is on.
   */
  public boolean memoryPrompt = true;
  public double perfectReachTarget = 3.0, perfectReachTolerance = .06;
  public double serverInactivitySeconds = 60, resultGraceSeconds = 3;
  public int jumpWindowTicks = 4;
  public boolean reducedMotion = false, chartPoints = true, chartGrid = true;
  public boolean anonymizeExports = true, exportMotion = true, openAfterExport = false;
  public int retention = 100;
  public double inactivitySeconds = 8, correlationMillis = 250;

  public void validate() {
    if (schemaVersion != 1 && schemaVersion != SCHEMA)
      throw new IllegalArgumentException("Unsupported config schema " + schemaVersion);
    schemaVersion = SCHEMA;
    perfectReachTarget = clamp(perfectReachTarget, .1, 10);
    perfectReachTolerance = clamp(perfectReachTolerance, 0, .5);
    jumpWindowTicks = Math.max(0, Math.min(10, jumpWindowTicks));
    serverInactivitySeconds = clamp(serverInactivitySeconds, 15, 300);
    resultGraceSeconds = clamp(resultGraceSeconds, .5, 5);
    retention = Math.max(1, Math.min(1000, retention));
    inactivitySeconds = clamp(inactivitySeconds, 2, 120);
    correlationMillis = clamp(correlationMillis, 50, 500);
  }

  private static double clamp(double v, double min, double max) {
    return Double.isFinite(v) ? Math.max(min, Math.min(max, v)) : min;
  }
}
