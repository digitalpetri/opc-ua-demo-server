package com.digitalpetri.opcua.server.namespace.demo.alarms;

import java.util.List;
import org.eclipse.milo.opcua.sdk.server.conditions.Condition;

/** A machine's process Variables and Conditions, bound once for the lifetime of the plant. */
interface EquipmentModel {

  List<Condition> conditions();

  /** Publish this equipment's inputs from the shared plant sample. */
  void publish(PlantSimulation.Sample sample);

  /** Evaluate after every machine has published its inputs. */
  void evaluate(PlantSimulation.Sample sample);
}
