package com.digitalpetri.opcua.server;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OpcUaDemoServerConfigurationTest {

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
}
