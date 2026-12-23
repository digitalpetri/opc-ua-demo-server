package com.digitalpetri.opcua.server.namespace.demo.signals;

import java.time.Instant;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** Anchor source timestamps to UTC once, then advance all signals with monotonic elapsed time. */
final class SignalClock {

  private final Instant start;
  private final LongSupplier nanoTime;
  private final long startNanos;
  private SignalSample sample;

  SignalClock(Instant start, LongSupplier nanoTime) {
    this.start = start;
    this.nanoTime = nanoTime;
    startNanos = nanoTime.getAsLong();
    sample = new SignalSample(start, 0);
  }

  // Materialize each tick only if a client reads or samples it. No timer or idle work is needed.
  synchronized SignalSample current() {
    long elapsed = nanoTime.getAsLong() - startNanos;
    long tick = TimeUnit.NANOSECONDS.toMillis(elapsed) / SignalSample.INTERVAL_MILLIS;
    if (sample.tick != tick) {
      sample = new SignalSample(start, tick);
    }
    return sample;
  }
}
