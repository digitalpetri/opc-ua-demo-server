package com.digitalpetri.opcua.server.namespace.demo.alarms;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.Unsigned.uint;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.opcua.server.OpcUaDemoServer;
import com.digitalpetri.opcua.server.OpcUaTestClient;
import com.digitalpetri.opcua.server.OpcUaTestServerBuilder;
import com.digitalpetri.opcua.server.namespace.demo.types.SimulationMode;
import com.digitalpetri.opcua.server.namespace.demo.types.SimulationScenario;
import com.typesafe.config.ConfigFactory;
import io.netty.channel.Channel;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import org.eclipse.milo.opcua.sdk.client.OpcUaClient;
import org.eclipse.milo.opcua.sdk.server.Session;
import org.eclipse.milo.opcua.sdk.server.SessionListener;
import org.eclipse.milo.opcua.sdk.server.conditions.ConditionManager;
import org.eclipse.milo.opcua.sdk.server.conditions.ExclusiveLimitState;
import org.eclipse.milo.opcua.sdk.server.conditions.NonExclusiveLevelAlarm;
import org.eclipse.milo.opcua.sdk.server.nodes.UaMethodNode;
import org.eclipse.milo.opcua.sdk.server.nodes.UaNode;
import org.eclipse.milo.opcua.stack.core.AttributeId;
import org.eclipse.milo.opcua.stack.core.UaException;
import org.eclipse.milo.opcua.stack.core.types.builtin.NodeId;
import org.eclipse.milo.opcua.stack.core.types.builtin.StatusCode;
import org.eclipse.milo.opcua.stack.core.types.builtin.Variant;
import org.eclipse.milo.opcua.stack.core.types.enumerated.TimestampsToReturn;
import org.eclipse.milo.opcua.stack.core.types.structured.CallMethodRequest;
import org.eclipse.milo.opcua.stack.core.types.structured.CallMethodResult;
import org.eclipse.milo.opcua.stack.transport.client.CurrentChannelProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Exercise ownership when the transport, Session and plant have different lifetimes. */
class SimulationLifecycleIT {
  private static final String SIM = "Demo.Alarms.Simulation";
  private static final NodeId LEVEL =
      new NodeId(2, AlarmNodesFragment.TANK_FARM_ID + ".TK-200.LevelAlarm");

  @TempDir Path directory;
  private OpcUaDemoServer demo;
  private OpcUaClient owner;
  private Session session;

  private void startPaused(int timeoutMillis) throws Exception {
    demo =
        OpcUaTestServerBuilder.builder()
            .withDataDir(directory)
            .withConfig(ConfigFactory.parseMap(Map.of("address-space.alarms.enabled", true)))
            .build();
    demo.startup();
    owner = OpcUaTestClient.create(demo.getServer(), b -> b.setSessionTimeout(uint(timeoutMillis)));
    owner.connect();
    session = demo.getServer().getSessionManager().getAllSessions().getFirst();
    command(owner, "SetMode", Variant.ofEnum(SimulationMode.Manual));
    command(owner, "SetPaused", Variant.ofBoolean(true));
    command(owner, "Start", Variant.ofEnum(SimulationScenario.TankFill));
  }

  @AfterEach
  void shutdown() throws Exception {
    try {
      if (owner != null) owner.disconnect();
    } finally {
      if (demo != null) demo.shutdown();
    }
  }

  // Part 4 §5.7.3.1. Reactivating on a replacement channel must preserve the operator's scene.
  @Test
  void theSameSessionCanContinueSteppingAfterAChannelDrop() throws Exception {
    startPaused(60_000);
    command(owner, "Step", Variant.ofUInt32(uint(20)));
    var reactivated = new CompletableFuture<Session>();
    demo.getServer()
        .getSessionManager()
        .addSessionListener(
            new SessionListener() {
              @Override
              public void onSessionEndpointChanged(Session moved) {
                reactivated.complete(moved);
              }
            });

    Channel channel =
        assertInstanceOf(CurrentChannelProvider.class, owner.getTransport()).getCurrentChannel();
    assertNotNull(channel);
    channel.close();
    assertSame(session, reactivated.get(15, SECONDS));

    command(owner, "Step", Variant.ofUInt32(uint(10)));
    assertEquals(uint(30), read(owner, "ElapsedSeconds"));
  }

  // Losing a client without CloseSession must free even a paused plant for the next visitor.
  @Test
  void sessionTimeoutRestoresAutomaticWithoutAnotherCommand() throws Exception {
    startPaused(5_000);
    var resumed = new CompletableFuture<Void>();
    node("Paused")
        .addAttributeObserver((_, attribute, _) -> {
          if (attribute == AttributeId.Value) resumed.complete(null);
        });

    owner.getTransport().disconnect().get(10, SECONDS);
    resumed.get(15, SECONDS);
    assertTrue(session.isClosed());

    OpcUaClient visitor = OpcUaTestClient.create(demo.getServer());
    visitor.connect();
    try {
      assertEquals(SimulationMode.Automatic.getValue(), read(visitor, "Mode"));
      assertEquals(false, read(visitor, "Paused"));
      command(visitor, "SetMode", Variant.ofEnum(SimulationMode.Manual));
    } finally {
      visitor.disconnect();
    }
  }

  // Hold the first sample until shutdown closes the Session. The remaining samples still
  // have to reach the registered alarm before the fragment releases it.
  @Test
  void shutdownDrainsAnInFlightStepBeforeUnregisteringConditions() throws Exception {
    startPaused(60_000);
    ConditionManager manager = demo.getServer().getConditionManager();
    NonExclusiveLevelAlarm level =
        assertInstanceOf(NonExclusiveLevelAlarm.class, manager.findCondition(LEVEL).orElseThrow());
    var started = new CompletableFuture<Void>();
    var closed = new CompletableFuture<Void>();
    session.addLifecycleListener((_, _) -> closed.complete(null));
    node("ElapsedSeconds")
        .addAttributeObserver((_, attribute, _) -> {
          if (attribute == AttributeId.Value && started.complete(null)) {
            closed.orTimeout(10, SECONDS).join();
          }
        });

    // Invoke directly so the result survives the server closing the transport.
    UaMethodNode step = (UaMethodNode) node("Step");
    CallMethodRequest request = request("Step", Variant.ofUInt32(uint(60)));
    CompletableFuture<CallMethodResult> result =
        CompletableFuture.supplyAsync(() ->
            step.getInvocationHandler(request.getObjectId())
                .invoke(() -> Optional.of(session), request));
    started.get(10, SECONDS);
    demo.shutdown();

    assertEquals(StatusCode.GOOD, result.get(10, SECONDS).getStatusCode());
    assertTrue(level.isLimitActive(ExclusiveLimitState.HIGH_HIGH), "HighHigh at the last sample");
    assertTrue(manager.findCondition(LEVEL).isEmpty());
  }

  private UaNode node(String name) {
    return demo.getServer()
        .getAddressSpaceManager()
        .getManagedNode(new NodeId(2, SIM + "." + name))
        .orElseThrow();
  }

  private static Object read(OpcUaClient client, String name) throws UaException {
    return client
        .readValue(0, TimestampsToReturn.Neither, new NodeId(2, SIM + "." + name))
        .value()
        .value();
  }

  private static CallMethodRequest request(String name, Variant input) {
    return new CallMethodRequest(
        new NodeId(2, SIM), new NodeId(2, SIM + "." + name), new Variant[] {input});
  }

  private static void command(OpcUaClient client, String name, Variant input) throws UaException {
    assertEquals(
        StatusCode.GOOD,
        client.call(List.of(request(name, input))).getResults()[0].getStatusCode(),
        name);
  }
}
