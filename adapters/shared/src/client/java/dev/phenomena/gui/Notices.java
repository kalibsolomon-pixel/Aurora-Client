package dev.phenomena.gui;

import dev.phenomena.PhenomenaClient;
import net.minecraft.client.Minecraft;

/** The dashboard's single status line. Call from any thread; updates land on the client thread. */
public final class Notices {
  public enum Level {
    INFO,
    OK,
    ERROR
  }

  private static volatile String text = "";
  private static volatile String maskedText = "";
  public static volatile Level level = Level.INFO;
  public static volatile long at;

  private Notices() {}

  public static String display() {
    return com.aurora.client.util.StreamerMode.hideOtherNames() ? maskedText : text;
  }

  public static void post(String message, Level l) {
    post(message, l, message);
  }

  static void post(String message, Level l, String withoutPath) {
    Runnable apply =
        () -> {
          maskedText = withoutPath;
          text = message;
          level = l;
          at = System.currentTimeMillis();
          PhenomenaClient.status = message;
          if (l == Level.ERROR) PhenomenaClient.LOG.warn("{}", message);
        };
    var mc = Minecraft.getInstance();
    if (mc == null || mc.isSameThread()) apply.run();
    else mc.execute(apply);
  }

  public static boolean recent() {
    return !text.isEmpty() && System.currentTimeMillis() - at < 8000;
  }
}
