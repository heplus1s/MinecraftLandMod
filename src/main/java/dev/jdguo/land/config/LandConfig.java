package dev.jdguo.land.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSyntaxException;
import dev.jdguo.land.LandMod;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;

public final class LandConfig {
   private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
   private static final int DEFAULT_MAX = 32;
   private static Path path;
   private static long seenMillis = Long.MIN_VALUE;
   private static int maxClaims = 32;
   private static boolean botWarBreak;
   private static boolean botWarCapture;

   private LandConfig() {
   }

   public static void load() {
      path = FabricLoader.getInstance().getConfigDir().resolve("landmod.json");
      if (Files.notExists(path)) {
         writeDefault();
      }

      read();
   }

   public static int maxClaimsPerPlayer() {
      refresh();
      return maxClaims;
   }

   public static boolean botWarBreakEnabled() {
      refresh();
      return botWarBreak;
   }

   public static boolean botWarCaptureEnabled() {
      refresh();
      return botWarCapture;
   }

   private static void refresh() {
      if (path != null && !Files.notExists(path)) {
         try {
            long var0 = Files.getLastModifiedTime(path).toMillis();
            if (var0 != seenMillis) {
               read();
            }
         } catch (IOException var2) {
            botWarCapture = false;
            botWarBreak = false;
            seenMillis = Long.MIN_VALUE;
            LandMod.LOGGER.warn("Could not check landmod config", (Throwable)var2);
         }
      } else {
         botWarCapture = false;
         botWarBreak = false;
         seenMillis = Long.MIN_VALUE;
      }
   }

   private static void read() {
      try (BufferedReader reader = Files.newBufferedReader(path)) {
         FileModel config = GSON.fromJson(reader, FileModel.class);
         maxClaims = config == null ? DEFAULT_MAX : config.maxClaimsPerPlayer;
         botWarBreak = config != null && explicitTrue(config.botWarBreakEnabled);
         botWarCapture = config != null && explicitTrue(config.botWarCaptureEnabled);
         seenMillis = Files.getLastModifiedTime(path).toMillis();
      } catch (JsonSyntaxException | IOException error) {
         botWarCapture = false;
         botWarBreak = false;
         seenMillis = Long.MIN_VALUE;
         LandMod.LOGGER.warn("Could not read config/landmod.json, using {} claims per player", maxClaims, error);
      }
   }

   private static boolean explicitTrue(JsonElement value) {
      return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean() && value.getAsBoolean();
   }

   private static void writeDefault() {
      try {
         Files.createDirectories(path.getParent());
         try (BufferedWriter writer = Files.newBufferedWriter(path)) {
            GSON.toJson(new FileModel(), writer);
         }
      } catch (IOException error) {
         LandMod.LOGGER.warn("Could not write default landmod config", error);
      }
   }

   private static final class FileModel {
      int maxClaimsPerPlayer = 32;
      JsonElement botWarBreakEnabled = new JsonPrimitive(false);
      JsonElement botWarCaptureEnabled = new JsonPrimitive(false);
   }
}
