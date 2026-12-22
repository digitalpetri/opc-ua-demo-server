package com.digitalpetri.opcua.server.namespace.demo.alarms;

import static com.digitalpetri.opcua.server.namespace.demo.Util.deriveChildNodeId;
import static org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.Unsigned.uint;

import com.digitalpetri.opcua.server.namespace.demo.alarms.PlantSimulation.Sample;
import com.digitalpetri.opcua.server.namespace.demo.types.SimulationMode;
import com.digitalpetri.opcua.server.namespace.demo.types.SimulationPhase;
import com.digitalpetri.opcua.server.namespace.demo.types.SimulationScenario;
import java.util.List;
import org.eclipse.milo.opcua.sdk.core.ValueRanks;
import org.eclipse.milo.opcua.sdk.server.AccessContext;
import org.eclipse.milo.opcua.sdk.server.Session;
import org.eclipse.milo.opcua.sdk.server.conditions.Condition;
import org.eclipse.milo.opcua.sdk.server.methods.AbstractMethodInvocationHandler;
import org.eclipse.milo.opcua.sdk.server.methods.InvalidArgumentException;
import org.eclipse.milo.opcua.sdk.server.nodes.UaMethodNode;
import org.eclipse.milo.opcua.sdk.server.nodes.UaObjectNode;
import org.eclipse.milo.opcua.sdk.server.nodes.UaVariableNode;
import org.eclipse.milo.opcua.sdk.server.nodes.filters.AttributeFilter;
import org.eclipse.milo.opcua.sdk.server.nodes.filters.AttributeFilterContext;
import org.eclipse.milo.opcua.stack.core.AttributeId;
import org.eclipse.milo.opcua.stack.core.NamespaceTable;
import org.eclipse.milo.opcua.stack.core.NodeIds;
import org.eclipse.milo.opcua.stack.core.StatusCodes;
import org.eclipse.milo.opcua.stack.core.UaException;
import org.eclipse.milo.opcua.stack.core.types.UaEnumeratedType;
import org.eclipse.milo.opcua.stack.core.types.builtin.LocalizedText;
import org.eclipse.milo.opcua.stack.core.types.builtin.NodeId;
import org.eclipse.milo.opcua.stack.core.types.builtin.StatusCode;
import org.eclipse.milo.opcua.stack.core.types.builtin.Variant;
import org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.UInteger;
import org.eclipse.milo.opcua.stack.core.types.structured.Argument;
import org.eclipse.milo.opcua.stack.core.types.structured.CallMethodRequest;
import org.jspecify.annotations.Nullable;

/** Runtime controls for one shared plant. All mutations pass through the fragment's tick lock. */
final class SimulationNodes {

  @FunctionalInterface
  interface Command {
    boolean apply() throws UaException;
  }

  @FunctionalInterface
  interface CommandHandler {
    void execute(Session session, Command command) throws UaException;
  }

  @FunctionalInterface
  private interface Method {
    boolean invoke(Variant[] inputs) throws UaException;
  }

  private final AlarmNodeFactory factory;
  private final List<EquipmentModel> models;
  private final CommandHandler commands;
  private final NodeId id;
  private final UaVariableNode mode;
  private final UaVariableNode scenario;
  private final UaVariableNode phase;
  private final UaVariableNode elapsed;
  private final UaVariableNode paused;
  private final UaVariableNode nextAction;

  // Only the controller reference and immutable mode are consulted outside tickLock.
  private volatile PlantSimulation plant = new PlantSimulation(SimulationMode.Automatic);
  private volatile @Nullable Session controller;
  private @Nullable Sample lastPublished;

  SimulationNodes(
      AlarmNodeFactory factory,
      NodeId parent,
      List<EquipmentModel> models,
      CommandHandler commands) {
    this.factory = factory;
    this.models = models;
    this.commands = commands;

    UaObjectNode simulation = factory.areaNode(parent, "Simulation");
    factory.addComponent(simulation, parent);
    simulation.setDescription(
        LocalizedText.english(
            "SetMode changes the shared plant. Select Automatic to release control."));
    id = simulation.getNodeId();

    NamespaceTable namespaces = factory.nodeContext().getNamespaceTable();
    NodeId modeType = SimulationMode.TYPE_ID.toNodeId(namespaces).orElseThrow();
    NodeId scenarioType = SimulationScenario.TYPE_ID.toNodeId(namespaces).orElseThrow();
    NodeId phaseType = SimulationPhase.TYPE_ID.toNodeId(namespaces).orElseThrow();

    Sample initial = plant.sample();
    mode = factory.variable(id, "Mode", modeType, Variant.ofEnum(initial.mode()));
    scenario = factory.variable(id, "Scenario", scenarioType, Variant.ofEnum(initial.scenario()));
    phase = factory.variable(id, "Phase", phaseType, Variant.ofEnum(initial.phase()));
    elapsed =
        factory.variable(
            id, "ElapsedSeconds", NodeIds.UInt32, Variant.ofUInt32(uint(initial.elapsed())));
    paused = factory.booleanVariable(id, "Paused", initial.paused());
    nextAction = factory.stringVariable(id, "NextAction", initial.nextAction());

    // The advertised choices also constrain the corresponding Method. None is a valid
    // Scenario reading, but it cannot be started.
    SimulationMode[] modes = SimulationMode.values();
    SimulationScenario[] scenarios = PlantSimulation.SCENARIOS.toArray(SimulationScenario[]::new);
    factory.variable(id, "AvailableModes", modeType, new Variant(modes));
    factory.variable(id, "AvailableScenarios", scenarioType, new Variant(scenarios));

    method(
        "SetMode",
        "Select Automatic, Manual or Off. Changing mode resets process inputs and keeps operator work.",
        inputs -> setMode(enumValue(inputs[0], modes)),
        argument("mode", modeType, "The operating mode to select."));

    method(
        "Start",
        "Start a scenario from Manual Ready, including while paused.",
        inputs -> plant.start(enumValue(inputs[0], scenarios)),
        argument(
            "scenario", scenarioType, "The incident to start. None is a readback value only."));

    method(
        "SetPaused",
        "Pause the simulation clock. Commands and real-time shelving timers continue.",
        inputs -> plant.setPaused(flag(inputs)),
        argument("paused", NodeIds.Boolean, "True to pause, false to resume."));

    method(
        "Step",
        "Advance the paused simulation, evaluating every intermediate sample.",
        this::step,
        argument("seconds", NodeIds.UInt32, "1 to 60 simulated seconds. Stops at Ready."));

    method(
        "ResetTrip",
        "Release the P-101 trip latch. Call Recover to restart.",
        inputs -> plant.resetTrip());

    method(
        "SetCommsLoss",
        "Interrupt or restore PLC-01 tank telemetry in Manual.",
        inputs -> plant.setCommsLoss(flag(inputs)),
        argument("lost", NodeIds.Boolean, "True to interrupt, false to restore."));

    method(
        "Recover",
        "Restore normal operation after clearing any trip or link loss. Preserves pause.",
        inputs -> plant.recover());
  }

  boolean canDisable(Session session) {
    return controller == session && !session.isClosed() && plant.mode() == SimulationMode.Manual;
  }

  private boolean canControl(Session session) {
    Session owner = controller;
    return owner == null || owner == session || owner.isClosed();
  }

  void execute(Session session, Command command) throws UaException {
    if (session.isClosed()) {
      throw new UaException(StatusCodes.Bad_SessionClosed);
    }
    releaseClosedController();
    if (controller != null && controller != session) {
      throw new UaException(StatusCodes.Bad_UserAccessDenied);
    }

    if (!command.apply()) {
      throw new UaException(StatusCodes.Bad_InvalidState);
    }
    controller = plant.mode() == SimulationMode.Automatic && !plant.paused() ? null : session;
    publish();
  }

  void advance() {
    if (!releaseClosedController() && plant.advance()) {
      publish();
    }
  }

  // Check even when paused or off. A channel reconnect keeps its Session and the current scene.
  private boolean releaseClosedController() {
    Session owner = controller;
    if (owner == null || !owner.isClosed()) {
      return false;
    }
    controller = null;
    return setMode(SimulationMode.Automatic);
  }

  private boolean setMode(SimulationMode requested) {
    SimulationMode previous = plant.mode();
    if (previous != requested) {
      plant = new PlantSimulation(requested);
    } else if (requested == SimulationMode.Automatic) {
      // Selecting Automatic resumes a paused load cycle without restarting it.
      plant.setPaused(false);
    }

    publish();
    if (previous == SimulationMode.Manual && requested != SimulationMode.Manual) {
      restoreDisabledConditions();
    }
    return true;
  }

  // Only the manual controller can disable a Condition. On exit, re-enable it through Milo's
  // own Method after evaluating the destination inputs. Never fabricate a retraction or Ack.
  private void restoreDisabledConditions() {
    for (EquipmentModel model : models) {
      for (Condition condition : model.conditions()) {
        if (!condition.isEnabled()) {
          UaMethodNode enable = condition.getNode().getEnableMethodNode();
          NodeId objectId = condition.getConditionId();
          var call = new CallMethodRequest(objectId, enable.getNodeId(), new Variant[0]);
          StatusCode status =
              enable
                  .getInvocationHandler(objectId)
                  .invoke(AccessContext.INTERNAL, call)
                  .getStatusCode();
          if (status.isBad() && !condition.isEnabled()) {
            throw new IllegalStateException("Cannot re-enable " + objectId + " (" + status + ")");
          }
        }
      }
    }
  }

  private boolean step(Variant[] inputs) throws UaException {
    if (!(inputs[0].value() instanceof UInteger seconds)) {
      throw invalidArgument(StatusCodes.Bad_TypeMismatch);
    }
    if (seconds.longValue() < 1 || seconds.longValue() > 60) {
      throw invalidArgument(StatusCodes.Bad_OutOfRange);
    }
    int advanced = 0;
    while (advanced < seconds.intValue() && plant.step()) {
      publish();
      advanced++;
    }
    return advanced > 0;
  }

  void publish() {
    Sample sample = plant.sample();
    if (sample.equals(lastPublished)) {
      return;
    }

    factory.setValue(mode, Variant.ofEnum(sample.mode()));
    factory.setValue(scenario, Variant.ofEnum(sample.scenario()));
    factory.setValue(phase, Variant.ofEnum(sample.phase()));
    factory.setValue(elapsed, Variant.ofUInt32(uint(sample.elapsed())));
    factory.setValue(paused, Variant.ofBoolean(sample.paused()));
    factory.setValue(nextAction, Variant.ofString(sample.nextAction()));

    for (EquipmentModel model : models) {
      model.publish(sample);
    }
    for (EquipmentModel model : models) {
      model.evaluate(sample);
    }
    lastPublished = sample;
  }

  // OPC UA encodes Enumeration values as Int32. A local invocation may already carry
  // the typed value. Never treat the declaration order of a Java enum as its wire code.
  private static <E extends UaEnumeratedType> E enumValue(Variant input, E[] choices)
      throws InvalidArgumentException {
    Object raw = input.value();
    for (E choice : choices) {
      if (raw == choice || raw instanceof Integer code && code == choice.getValue()) {
        return choice;
      }
    }
    throw invalidArgument(
        raw instanceof Integer || raw instanceof UaEnumeratedType
            ? StatusCodes.Bad_OutOfRange
            : StatusCodes.Bad_TypeMismatch);
  }

  private static InvalidArgumentException invalidArgument(long status) {
    return InvalidArgumentException.builder(1).reject(0, status).build();
  }

  private static boolean flag(Variant[] inputs) throws UaException {
    if (!(inputs[0].value() instanceof Boolean value)) {
      throw invalidArgument(StatusCodes.Bad_TypeMismatch);
    }
    return value;
  }

  private static Argument argument(String name, NodeId type, String description) {
    return new Argument(name, type, ValueRanks.Scalar, null, LocalizedText.english(description));
  }

  private void method(String name, String description, Method action, Argument... inputs) {
    UaMethodNode method =
        UaMethodNode.builder(factory.nodeContext())
            .setNodeId(deriveChildNodeId(id, name))
            .setBrowseName(factory.qualifiedName(name))
            .setDisplayName(LocalizedText.english(name))
            .setDescription(LocalizedText.english(description))
            .setExecutable(true)
            .setUserExecutable(true)
            .addAttributeFilter(
                new AttributeFilter() {
                  @Override
                  public @Nullable Object getAttribute(
                      AttributeFilterContext context, AttributeId attribute) {
                    if (attribute == AttributeId.UserExecutable) {
                      return context
                          .getSession()
                          .map(SimulationNodes.this::canControl)
                          .orElse(true);
                    }
                    return context.getAttribute(attribute);
                  }
                })
            .buildAndAdd();
    factory.addComponent(method, id);
    if (inputs.length > 0) {
      method.setInputArguments(inputs);
    }

    method.setInvocationHandler(
        new AbstractMethodInvocationHandler(method) {
          @Override
          public Argument[] getInputArguments() {
            return inputs;
          }

          @Override
          public Argument[] getOutputArguments() {
            return new Argument[0];
          }

          @Override
          protected Variant[] invoke(InvocationContext context, Variant[] values)
              throws UaException {
            Session session =
                context
                    .getSession()
                    .orElseThrow(() -> new UaException(StatusCodes.Bad_SessionIdInvalid));
            commands.execute(session, () -> action.invoke(values));
            return new Variant[0];
          }
        });
  }
}
