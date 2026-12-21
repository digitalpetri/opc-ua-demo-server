package com.digitalpetri.opcua.server.namespace.demo.alarms;

import com.typesafe.config.Config;

/** Selects the plant driver and its operator controls for the lifetime of the namespace. */
public enum AlarmProfile {
  EXERCISE("exercise"),
  TOUR("tour"),
  MANUAL("manual");

  private final String name;

  AlarmProfile(String name) {
    this.name = name;
  }

  public String configName() {
    return name;
  }

  public static AlarmProfile from(Config config) {
    String key = "address-space.alarms.profile";
    if (!config.hasPathOrNull(key)) {
      return EXERCISE;
    }

    String value = config.getString(key);
    for (AlarmProfile profile : values()) {
      if (profile.name.equals(value)) {
        return profile;
      }
    }
    throw new IllegalArgumentException(key + " must be exercise, tour or manual");
  }
}
