package com.digitalpetri.opcua.server.namespace.demo.alarms;

import static com.digitalpetri.opcua.server.namespace.demo.Util.deriveChildNodeId;
import static org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.Unsigned.uint;

import java.util.List;
import org.eclipse.milo.opcua.sdk.core.ValueRanks;
import org.eclipse.milo.opcua.sdk.server.methods.AbstractMethodInvocationHandler;
import org.eclipse.milo.opcua.sdk.server.nodes.UaMethodNode;
import org.eclipse.milo.opcua.sdk.server.nodes.UaObjectNode;
import org.eclipse.milo.opcua.sdk.server.nodes.UaVariableNode;
import org.eclipse.milo.opcua.sdk.server.nodes.filters.AttributeFilter;
import org.eclipse.milo.opcua.sdk.server.nodes.filters.AttributeFilterContext;
import org.eclipse.milo.opcua.stack.core.AttributeId;
import org.eclipse.milo.opcua.stack.core.NodeIds;
import org.eclipse.milo.opcua.stack.core.StatusCodes;
import org.eclipse.milo.opcua.stack.core.UaException;
import org.eclipse.milo.opcua.stack.core.types.builtin.DataValue;
import org.eclipse.milo.opcua.stack.core.types.builtin.LocalizedText;
import org.eclipse.milo.opcua.stack.core.types.builtin.NodeId;
import org.eclipse.milo.opcua.stack.core.types.builtin.Variant;
import org.eclipse.milo.opcua.stack.core.types.structured.Argument;
import org.jspecify.annotations.Nullable;

/** UA bindings for the shared process. All mutations pass through the fragment's tick lock. */
final class SimulationNodes {

  /** Return false to reject a command without changing the process. */
  @FunctionalInterface
  interface Command {
    boolean apply(PlantSimulation plant);
  }

  @FunctionalInterface
  interface Control {
    boolean write(PlantSimulation plant, boolean value);
  }

  @FunctionalInterface
  interface CommandHandler {
    void execute(Command command) throws UaException;
  }

  @FunctionalInterface
  private interface Method {
    void invoke(Variant[] inputs) throws UaException;
  }

  private final PlantSimulation plant = new PlantSimulation();
  private final AlarmNodeFactory factory;
  private final List<EquipmentModel> models;
  private final NodeId id;
  private final UaVariableNode scenario;
  private final UaVariableNode phase;
  private final UaVariableNode elapsed;
  private final UaVariableNode paused;
  private final UaVariableNode nextAction;

  SimulationNodes(
      AlarmNodeFactory factory,
      NodeId parent,
      List<EquipmentModel> models,
      CommandHandler commands) {
    this.factory = factory;
    this.models = models;

    UaObjectNode simulation = factory.areaNode(parent, "Simulation");
    factory.addComponent(simulation, parent);
    id = simulation.getNodeId();
    scenario = factory.stringVariable(id, "Scenario", "None");
    phase = factory.stringVariable(id, "Phase", "Ready");
    elapsed =
        factory.variable(id, "ElapsedSeconds", NodeIds.UInt32, Variant.ofUInt32(uint(0)), false);
    paused = factory.booleanVariable(id, "Paused", false);
    nextAction = factory.stringVariable(id, "NextAction", "");

    if (factory.profile() == AlarmProfile.TOUR) {
      plant.start(PlantSimulation.Scenario.Tour);
    } else {
      addManualControls(commands);
    }
  }

  void publish() {
    publish(plant.sample());
  }

  private void publish(PlantSimulation.Sample sample) {
    factory.setValue(scenario, Variant.ofString(sample.scenario().name()));
    factory.setValue(phase, Variant.ofString(sample.phase().name()));
    factory.setValue(elapsed, Variant.ofUInt32(uint(sample.elapsed())));
    factory.setValue(paused, Variant.ofBoolean(sample.paused()));
    factory.setValue(nextAction, Variant.ofString(sample.nextAction()));

    for (EquipmentModel model : models) {
      model.publish(sample);
    }
    for (EquipmentModel model : models) {
      model.evaluate(sample);
    }
  }

  void advance() {
    if (plant.advance()) {
      publish();
    }
  }

  void execute(Command command) throws UaException {
    PlantSimulation.Sample before = plant.sample();
    if (!command.apply(plant)) {
      throw new UaException(StatusCodes.Bad_InvalidState);
    }
    PlantSimulation.Sample after = plant.sample();
    if (!before.equals(after)) {
      publish(after);
    }
  }

  private void addManualControls(CommandHandler commands) {
    factory.variable(
        id,
        "AvailableScenarios",
        NodeIds.String,
        Variant.ofStringArray(PlantSimulation.SCENARIOS.toArray(String[]::new)),
        false);

    method(
        "Start",
        "Start a scenario from Ready.",
        inputs -> {
          if (!(inputs[0].value() instanceof String name)
              || !PlantSimulation.SCENARIOS.contains(name)) {
            throw new UaException(StatusCodes.Bad_InvalidArgument);
          }
          PlantSimulation.Scenario requested = PlantSimulation.Scenario.valueOf(name);
          commands.execute(simulation -> simulation.start(requested));
        },
        new Argument(
            "name",
            NodeIds.String,
            ValueRanks.Scalar,
            null,
            LocalizedText.english("An exact name from AvailableScenarios.")));

    method(
        "SetPaused",
        "Pause or resume simulation time. Condition actions remain available.",
        inputs -> {
          if (!(inputs[0].value() instanceof Boolean value)) {
            throw new UaException(StatusCodes.Bad_InvalidArgument);
          }
          commands.execute(simulation -> simulation.setPaused(value));
        },
        new Argument(
            "paused",
            NodeIds.Boolean,
            ValueRanks.Scalar,
            null,
            LocalizedText.english("True to pause, false to resume.")));

    method(
        "Recover",
        "Resume and restore normal operation after clearing any trip or link loss.",
        inputs -> commands.execute(PlantSimulation::recover));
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
            action.invoke(values);
            return new Variant[0];
          }
        });
  }

  static void bindControl(UaVariableNode node, CommandHandler commands, Control control) {
    node.getFilterChain()
        .addLast(
            new AttributeFilter() {
              @Override
              public void writeAttribute(
                  AttributeFilterContext context, AttributeId attribute, @Nullable Object value)
                  throws UaException {
                if (attribute != AttributeId.Value) {
                  context.writeAttribute(attribute, value);
                  return;
                }
                if (!(value instanceof DataValue data)
                    || !(data.getValue().value() instanceof Boolean input)) {
                  throw new UaException(StatusCodes.Bad_TypeMismatch);
                }

                // Consume pulses without storing true. The PLC publishes its maintained
                // force via setValue, bypassing this client write filter.
                commands.execute(simulation -> control.write(simulation, input));
              }
            });
  }
}
