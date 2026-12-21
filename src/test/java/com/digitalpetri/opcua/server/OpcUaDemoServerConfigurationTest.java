package com.digitalpetri.opcua.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import com.digitalpetri.opcua.server.namespace.demo.alarms.AlarmProfile;
import com.typesafe.config.Config;
import com.typesafe.config.ConfigFactory;
import com.typesafe.config.ConfigValueFactory;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OpcUaDemoServerConfigurationTest {

  // Older full copies have no profile key but explicitly turn CTT alarms on. Upgrading
  // must leave that file intact and retain the legacy plant for the migration release.
  @Test
  void freshAndUpgradedAlarmConfigurationsKeepCttIndependent(@TempDir Path directory)
      throws Exception {
    Path path = directory.resolve("server.conf");
    Config fresh = OpcUaDemoServer.loadConfiguration(path);
    String profile = "address-space.alarms.profile";
    String fixtures = "address-space.ctt.alarms-and-conditions.enabled";
    assertTrue(fresh.getBoolean("address-space.alarms.enabled"));
    assertTrue(fresh.getBoolean("address-space.ctt.enabled"));
    assertFalse(fresh.getBoolean(fixtures));
    assertEquals(AlarmProfile.EXERCISE, AlarmProfile.from(fresh));

    String oldFile =
        fresh
            .withoutPath(profile)
            .withValue(fixtures, ConfigValueFactory.fromAnyRef(true))
            .root()
            .render();
    Files.writeString(path, oldFile);
    Config upgraded = OpcUaDemoServer.loadConfiguration(path);
    assertTrue(upgraded.getBoolean(fixtures));
    assertEquals(AlarmProfile.EXERCISE, AlarmProfile.from(upgraded));
    assertEquals(oldFile, Files.readString(path));

    Files.writeString(path, profile + " = manual");
    Config minimal = OpcUaDemoServer.loadConfiguration(path);
    assertFalse(minimal.getBoolean(fixtures));
    assertEquals(AlarmProfile.MANUAL, AlarmProfile.from(minimal));
  }

  @Test
  void unknownAlarmProfileIsRejected() {
    Config config = ConfigFactory.parseString("address-space.alarms.profile = fast");
    IllegalArgumentException error =
        assertThrows(IllegalArgumentException.class, () -> AlarmProfile.from(config));
    assertTrue(error.getMessage().contains("address-space.alarms.profile"));
  }

  // A Docker bind mount of a missing host file creates an empty directory named server.conf.
  // Loading must fail instead of silently starting the server on the built-in defaults.
  @Test
  void directoryAtConfigPathFailsInsteadOfUsingDefaults(@TempDir Path directory) throws Exception {
    Path configFilePath = Files.createDirectory(directory.resolve("server.conf"));

    IOException error =
        assertThrows(IOException.class, () -> OpcUaDemoServer.loadConfiguration(configFilePath));

    assertTrue(
        error.getMessage().contains(configFilePath.toString()),
        "the error must name the offending path");
    assertTrue(Files.isDirectory(configFilePath), "the existing directory must be left alone");
  }

  // A dangling symlink must be reported as an invalid config path, not treated as a missing
  // file and fail with a misleading FileAlreadyExistsException from the first-run copy.
  @Test
  void danglingSymlinkFailsWithoutBeingReplaced(@TempDir Path directory) throws Exception {
    Path configFilePath = directory.resolve("server.conf");
    Path missingTarget = directory.resolve("missing.conf");
    Files.createSymbolicLink(configFilePath, missingTarget);

    IOException error =
        assertThrows(IOException.class, () -> OpcUaDemoServer.loadConfiguration(configFilePath));

    assertFalse(
        error instanceof FileAlreadyExistsException,
        "the error must describe the bad path, not a failed first-run copy");
    assertTrue(Files.isSymbolicLink(configFilePath), "the symlink must be left alone");
    assertTrue(
        Files.notExists(missingTarget, LinkOption.NOFOLLOW_LINKS),
        "no defaults may be written through the symlink");
  }

  // Kubernetes ConfigMap mounts present server.conf as a symlink to a regular file.
  @Test
  void symlinkToConfigFileLoadsOverrides(@TempDir Path directory) throws Exception {
    Path target = Files.writeString(directory.resolve("target.conf"), "bind-port = 4841");
    Path configFilePath = Files.createSymbolicLink(directory.resolve("server.conf"), target);

    Config config = OpcUaDemoServer.loadConfiguration(configFilePath);

    assertEquals(4841, config.getInt("bind-port"));
  }

  @Test
  void unreadableConfigFileFailsInsteadOfUsingDefaults(@TempDir Path directory) throws Exception {
    Path configFilePath = Files.writeString(directory.resolve("server.conf"), "bind-port = 4841");
    Files.setPosixFilePermissions(configFilePath, PosixFilePermissions.fromString("-w-------"));
    assumeFalse(Files.isReadable(configFilePath), "permissions are not enforced for this user");

    IOException error =
        assertThrows(IOException.class, () -> OpcUaDemoServer.loadConfiguration(configFilePath));

    assertTrue(error.getMessage().contains("not readable"), error.getMessage());
  }
}
