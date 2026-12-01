package io.lionweb.validation;

import io.lionweb.serialization.data.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.*;

/**
 * JMH benchmark for {@link ChunkValidator#validate(SerializationChunk)} and {@link
 * PartitionChunkValidator#validate(SerializationChunk)} on valid partitions of different sizes.
 *
 * <p>Each node has a classifier, a property, a reference to another node of the chunk and a
 * containment listing up to ten children. The chunk is built once per trial, so only the validation
 * is measured. Run it with {@code ./gradlew :core:jmhBenchmark -PjmhArgs="ChunkValidatorBenchmark
 * -prof gc"}: {@code gc.alloc.rate.norm} is the number of bytes allocated per validation.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 3, time = 2, timeUnit = TimeUnit.SECONDS)
@Measurement(iterations = 5, time = 2, timeUnit = TimeUnit.SECONDS)
@Fork(
    value = 1,
    jvmArgsAppend = {"-Xms6g", "-Xmx6g"})
@State(Scope.Benchmark)
public class ChunkValidatorBenchmark {

  private static final MetaPointer CONCEPT = MetaPointer.get("bench-lang", "1", "Concept");
  private static final MetaPointer CHILDREN = MetaPointer.get("bench-lang", "1", "children");
  private static final MetaPointer NAME = MetaPointer.get("bench-lang", "1", "name");
  private static final MetaPointer TARGET = MetaPointer.get("bench-lang", "1", "target");
  static final LanguageVersion LANGUAGE = LanguageVersion.of("bench-lang", "1");
  private static final int FAN_OUT = 10;

  @Param({"1000", "100000", "1000000"})
  public int nodes;

  private SerializationChunk chunk;
  private final ChunkValidator chunkValidator = new ChunkValidator();
  private final PartitionChunkValidator partitionChunkValidator = new PartitionChunkValidator();

  @Setup(Level.Trial)
  public void setup() {
    chunk = buildPartition(nodes);
    if (!chunkValidator.isValid(chunk) || !partitionChunkValidator.isValid(chunk)) {
      throw new IllegalStateException("The benchmark chunk should be valid");
    }
  }

  @Benchmark
  public ValidationResult chunkValidator() {
    return chunkValidator.validate(chunk);
  }

  @Benchmark
  public ValidationResult partitionChunkValidator() {
    return partitionChunkValidator.validate(chunk);
  }

  /** A tree in which node {@code i} contains nodes {@code FAN_OUT * i + 1} to {@code + FAN_OUT}. */
  static SerializationChunk buildPartition(int size) {
    SerializationChunk chunk = new SerializationChunk();
    chunk.setSerializationFormatVersion("2024.1");
    chunk.addLanguage(LANGUAGE);
    for (int i = 0; i < size; i++) {
      chunk.addClassifierInstance(buildNode(i, size));
    }
    return chunk;
  }

  /** Node {@code i} of the partition built by {@link #buildPartition(int)}. */
  static SerializedClassifierInstance buildNode(int i, int size) {
    SerializedClassifierInstance node = new SerializedClassifierInstance("n" + i, CONCEPT);
    node.setParentNodeID(i == 0 ? null : "n" + ((i - 1) / FAN_OUT));
    node.unsafeAppendPropertyValue(SerializedPropertyValue.get(NAME, "name" + i));
    List<String> children = new ArrayList<>(FAN_OUT);
    for (int c = FAN_OUT * i + 1; c <= FAN_OUT * i + FAN_OUT && c < size; c++) {
      children.add("n" + c);
    }
    if (!children.isEmpty()) {
      node.unsafeAppendContainmentValue(new SerializedContainmentValue(CHILDREN, children));
    }
    node.unsafeAppendReferenceValue(
        new SerializedReferenceValue(
            TARGET,
            Collections.singletonList(new SerializedReferenceValue.Entry("n" + (i / 2), null))));
    return node;
  }
}
