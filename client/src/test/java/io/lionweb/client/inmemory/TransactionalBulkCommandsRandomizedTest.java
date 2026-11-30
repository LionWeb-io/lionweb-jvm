package io.lionweb.client.inmemory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.lionweb.LionWebVersion;
import io.lionweb.client.api.ClassifierKey;
import io.lionweb.client.api.ClassifierResult;
import io.lionweb.client.api.HistorySupport;
import io.lionweb.client.api.RepositoryConfiguration;
import io.lionweb.serialization.data.MetaPointer;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import io.lionweb.serialization.data.SerializedContainmentValue;
import io.lionweb.serialization.data.SerializedPropertyValue;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * Sends random commands, valid and invalid, to the {@link InMemoryServer}, and verifies that each
 * command either is rejected leaving the repository exactly as it was, or leaves the repository
 * with well-formed trees.
 *
 * <p>The requests are obtained by changing the current content of the repository (moving, adding,
 * dropping and reordering nodes), sending all or part of the nodes affected, and sometimes
 * corrupting what is sent.
 */
public class TransactionalBulkCommandsRandomizedTest {
  private static final String REPO = "repo";
  private static final int SCENARIOS = 3000;
  private static final MetaPointer[] CLASSIFIERS = {
    MetaPointer.get("lang", "1", "A"),
    MetaPointer.get("lang", "1", "B"),
    MetaPointer.get("lang", "1", "C")
  };
  private static final MetaPointer[] CONTAINMENTS = {
    MetaPointer.get("lang", "1", "left"), MetaPointer.get("lang", "1", "right")
  };
  private static final MetaPointer PROPERTY = MetaPointer.get("lang", "1", "value");

  /** A node as the test sees it: what it contains is in two containments and the annotations. */
  private static final class Model {
    String id;
    String parent;
    int classifier;
    String value = "0";
    final List<List<String>> contents =
        Arrays.asList(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());

    Model copy() {
      Model copy = new Model();
      copy.id = id;
      copy.parent = parent;
      copy.classifier = classifier;
      copy.value = value;
      for (int i = 0; i < 3; i++) {
        copy.contents.get(i).addAll(contents.get(i));
      }
      return copy;
    }

    /** The node to send: ids are new strings, as they are in nodes which are deserialized. */
    SerializedClassifierInstance toNode() {
      SerializedClassifierInstance node =
          new SerializedClassifierInstance(new String(id), CLASSIFIERS[classifier]);
      node.setParentNodeID(parent == null ? null : new String(parent));
      node.unsafeAppendPropertyValue(SerializedPropertyValue.get(PROPERTY, value));
      for (int i = 0; i < 2; i++) {
        if (!contents.get(i).isEmpty()) {
          node.unsafeAppendContainmentValue(
              new SerializedContainmentValue(CONTAINMENTS[i], newStrings(contents.get(i))));
        }
      }
      if (!contents.get(2).isEmpty()) {
        node.setAnnotations(newStrings(contents.get(2)));
      }
      return node;
    }
  }

  private static List<String> newStrings(List<String> strings) {
    List<String> res = new ArrayList<>();
    for (String s : strings) {
      res.add(new String(s));
    }
    return res;
  }

  private Random random;
  private InMemoryServer server;
  private Map<String, Model> model;
  private int newNodes;

  @Test
  public void commandsAreRejectedWithoutChangesOrLeaveWellFormedTrees() {
    int accepted = 0;
    Set<BulkMessageKind> rejections = new HashSet<>();
    for (int seed = 0; seed < SCENARIOS; seed++) {
      random = new Random(seed);
      newNodes = 0;
      server = new InMemoryServer();
      server.createRepository(
          new RepositoryConfiguration(REPO, LionWebVersion.v2024_1, HistorySupport.DISABLED));
      int partitions = 1 + random.nextInt(3);
      for (int p = 0; p < partitions; p++) {
        int size = 1 + random.nextInt(seed % 5 == 0 ? 40 : 7);
        server.createPartitionFromChunk(REPO, randomTree("p" + p + "n", size));
      }
      assertWellFormed("seed " + seed);

      int commands = 1 + random.nextInt(4);
      for (int c = 0; c < commands; c++) {
        String description = "seed " + seed + ", command " + c;
        readModel();
        List<SerializedClassifierInstance> sent = null;
        Runnable command;
        int kind = random.nextInt(10);
        if (kind < 7) {
          List<SerializedClassifierInstance> nodes = randomStoreRequest();
          sent = nodes;
          command = () -> server.store(REPO, nodes);
        } else if (kind < 9) {
          List<SerializedClassifierInstance> nodes = randomCreatePartitionsRequest("q" + c + "n");
          sent = nodes;
          command = () -> server.createPartitionFromChunk(REPO, nodes);
        } else {
          List<String> ids = randomDeletePartitionsRequest();
          command = () -> server.deletePartitions(REPO, ids);
        }
        String before = snapshot();
        try {
          command.run();
          accepted++;
          if (sent != null) {
            for (SerializedClassifierInstance node : sent) {
              assertSame(node, server.getRepository(REPO).nodesByID.get(node.getID()), description);
            }
          }
        } catch (BulkCommandException e) {
          rejections.add(e.getKind());
          assertEquals(before, snapshot(), description + ": " + e.getMessage());
        }
        assertWellFormed(description);
      }
    }
    // The requests must be a mix of valid and invalid ones, for the test to be meaningful
    assertTrue(accepted > SCENARIOS / 2, "accepted: " + accepted);
    assertTrue(
        rejections.containsAll(
            Arrays.asList(
                BulkMessageKind.PARENT_MISSING,
                BulkMessageKind.PARENT_MISMATCH,
                BulkMessageKind.NODE_HAS_MULTIPLE_PARENTS,
                BulkMessageKind.NODE_LISTED_MORE_THAN_ONCE,
                BulkMessageKind.TREE_CYCLE,
                BulkMessageKind.DUPLICATE_NODE_ID,
                BulkMessageKind.PARTITION_HAS_PARENT,
                BulkMessageKind.PARTITION_ALREADY_EXISTS,
                BulkMessageKind.NODE_ALREADY_EXISTS,
                BulkMessageKind.NODE_IS_NOT_PARTITION)),
        "rejections: " + rejections);
  }

  //
  // Verifications
  //

  /** Everything the repository holds, in a form which can be compared. */
  private String snapshot() {
    RepositoryData data = server.getRepository(REPO);
    StringBuilder sb = new StringBuilder();
    sb.append(data.partitionIDs).append(server.listPartitionIDs(REPO)).append('\n');
    for (SerializedClassifierInstance node : new TreeMap<>(data.nodesByID).values()) {
      sb.append(node).append('\n');
    }
    Map<String, String> byClassifier = new TreeMap<>();
    server
        .nodesByClassifier(REPO)
        .forEach((key, result) -> byClassifier.put(key.toString(), result.getIds().toString()));
    return sb.append(byClassifier).toString();
  }

  private void assertWellFormed(String description) {
    RepositoryData data = server.getRepository(REPO);
    assertTrue(
        server.checkConsistency().isSuccessful(),
        description + ": " + server.checkConsistency().getIssues());

    // The partitions are the nodes without parent
    Set<String> partitions = new LinkedHashSet<>(server.listPartitionIDs(REPO));
    for (SerializedClassifierInstance node : data.nodesByID.values()) {
      assertEquals(
          node.getParentNodeID() == null, partitions.contains(node.getID()), description + node);
    }

    // Each node is reached exactly once from the partitions, through a node which is its parent
    Set<String> reached = new HashSet<>();
    List<String> pending = new ArrayList<>(partitions);
    while (!pending.isEmpty()) {
      String id = pending.remove(pending.size() - 1);
      SerializedClassifierInstance node = data.nodesByID.get(id);
      assertNotNull(node, description + ": missing node " + id);
      assertTrue(reached.add(id), description + ": node reached twice " + id);
      List<String> contents = new ArrayList<>(node.getChildren());
      contents.addAll(node.getAnnotations());
      for (String containedId : contents) {
        assertEquals(id, data.nodesByID.get(containedId).getParentNodeID(), description);
        pending.add(containedId);
      }
    }
    assertEquals(data.nodesByID.keySet(), reached, description);

    // The index by classifier lists each node once, under its classifier
    Map<ClassifierKey, ClassifierResult> byClassifier = server.nodesByClassifier(REPO);
    int indexed = 0;
    for (Map.Entry<ClassifierKey, ClassifierResult> entry : byClassifier.entrySet()) {
      assertEquals(entry.getValue().getSize(), entry.getValue().getIds().size(), description);
      indexed += entry.getValue().getSize();
      for (String id : entry.getValue().getIds()) {
        assertEquals(
            entry.getKey().getClassifierKey(),
            data.nodesByID.get(id).getClassifier().getKey(),
            description);
      }
    }
    assertEquals(data.nodesByID.size(), indexed, description);
  }

  //
  // Random requests
  //

  private void readModel() {
    model = new LinkedHashMap<>();
    for (SerializedClassifierInstance node :
        new TreeMap<>(server.getRepository(REPO).nodesByID).values()) {
      Model m = new Model();
      m.id = node.getID();
      m.parent = node.getParentNodeID();
      m.classifier = Arrays.asList(CLASSIFIERS).indexOf(node.getClassifier());
      m.value = node.getProperties().get(0).getValue();
      for (SerializedContainmentValue containment : node.getContainments()) {
        m.contents
            .get(Arrays.asList(CONTAINMENTS).indexOf(containment.getMetaPointer()))
            .addAll(containment.getChildrenIds());
      }
      m.contents.get(2).addAll(node.getAnnotations());
      model.put(m.id, m);
    }
  }

  private <T> T pick(List<T> list) {
    return list.get(random.nextInt(list.size()));
  }

  /** The id of a node which exists, most of the times. */
  private String randomId() {
    int r = random.nextInt(20);
    if (r == 0) {
      return "unknown";
    }
    if (r < 3 || model.isEmpty()) {
      return "new" + random.nextInt(4);
    }
    return pick(new ArrayList<>(model.keySet()));
  }

  private List<SerializedClassifierInstance> randomTree(String prefix, int size) {
    List<Model> models = new ArrayList<>();
    for (int i = 0; i < size; i++) {
      Model m = new Model();
      m.id = prefix + i;
      m.classifier = random.nextInt(3);
      if (i > 0) {
        Model parent = models.get(random.nextInt(i));
        m.parent = parent.id;
        parent.contents.get(random.nextInt(3)).add(m.id);
      }
      models.add(m);
    }
    List<SerializedClassifierInstance> nodes = new ArrayList<>();
    for (Model m : models) {
      nodes.add(m.toNode());
    }
    return nodes;
  }

  private void detach(Map<String, Model> nodes, String id, Set<String> touched) {
    Model parent = nodes.get(id).parent == null ? null : nodes.get(nodes.get(id).parent);
    if (parent != null) {
      for (List<String> contents : parent.contents) {
        contents.remove(id);
      }
      touched.add(parent.id);
    }
  }

  private List<SerializedClassifierInstance> randomStoreRequest() {
    Map<String, Model> nodes = new LinkedHashMap<>();
    for (Model m : model.values()) {
      nodes.put(m.id, m.copy());
    }
    // Changes to the current trees. Some are invalid, like moving a node under a descendant
    Set<String> touched = new LinkedHashSet<>();
    int changes = 1 + random.nextInt(3);
    for (int k = 0; k < changes && !nodes.isEmpty(); k++) {
      List<String> ids = new ArrayList<>(nodes.keySet());
      String x = pick(ids);
      String y = pick(ids);
      switch (random.nextInt(7)) {
        case 0: // x moves under y
          if (!x.equals(y)) {
            detach(nodes, x, touched);
            nodes.get(x).parent = y;
            nodes.get(y).contents.get(random.nextInt(3)).add(x);
            touched.add(x);
            touched.add(y);
          }
          break;
        case 1: // a new node under y
          Model added = new Model();
          added.id = "new" + (newNodes++ % 6);
          if (!nodes.containsKey(added.id)) {
            added.parent = y;
            added.classifier = random.nextInt(3);
            nodes.put(added.id, added);
            List<String> contents = nodes.get(y).contents.get(random.nextInt(3));
            contents.add(random.nextInt(contents.size() + 1), added.id);
            touched.add(added.id);
            touched.add(y);
          }
          break;
        case 2: // the parent of x drops it
          detach(nodes, x, touched);
          break;
        case 3: // y reorders what it contains
          for (List<String> contents : nodes.get(y).contents) {
            Collections.shuffle(contents, random);
          }
          touched.add(y);
          break;
        case 4: // x changes property and classifier
          nodes.get(x).value = Integer.toString(random.nextInt(100));
          nodes.get(x).classifier = random.nextInt(3);
          touched.add(x);
          break;
        case 5: // y moves a node from a containment to another
          List<String> from = nodes.get(y).contents.get(random.nextInt(3));
          if (!from.isEmpty()) {
            nodes.get(y).contents.get(random.nextInt(3)).add(from.remove(0));
          }
          touched.add(y);
          break;
        default: // x and y swap their parents
          String parentOfX = nodes.get(x).parent;
          String parentOfY = nodes.get(y).parent;
          if (!x.equals(y) && parentOfX != null && parentOfY != null) {
            detach(nodes, x, touched);
            detach(nodes, y, touched);
            nodes.get(x).parent = parentOfY;
            nodes.get(y).parent = parentOfX;
            nodes.get(parentOfY).contents.get(0).add(x);
            nodes.get(parentOfX).contents.get(1).add(y);
            touched.add(x);
            touched.add(y);
          }
      }
    }
    // What is sent: the nodes which changed, sometimes without one of them or with another node
    List<String> ids = new ArrayList<>(touched);
    if (random.nextInt(10) < 4 && !ids.isEmpty()) {
      ids.remove(random.nextInt(ids.size()));
    }
    if (random.nextInt(10) < 3 && !nodes.isEmpty()) {
      String other = pick(new ArrayList<>(nodes.keySet()));
      if (!ids.contains(other)) {
        ids.add(other);
      }
    }
    if (random.nextInt(10) < 2) {
      Collections.shuffle(ids, random);
    }
    List<Model> request = new ArrayList<>();
    for (String id : ids) {
      request.add(nodes.get(id).copy());
    }
    if (random.nextInt(10) < 3 && !request.isEmpty()) {
      corrupt(request);
    }
    List<SerializedClassifierInstance> res = new ArrayList<>();
    for (Model m : request) {
      res.add(m.toNode());
    }
    return res;
  }

  private void corrupt(List<Model> request) {
    Model victim = pick(request);
    List<String> contents = victim.contents.get(random.nextInt(3));
    switch (random.nextInt(8)) {
      case 0:
        victim.parent = randomId();
        break;
      case 1:
        victim.parent = null;
        break;
      case 2:
        contents.add(randomId());
        break;
      case 3:
        request.add(victim.copy());
        break;
      case 4:
        contents.add(victim.id);
        break;
      case 5:
        if (!contents.isEmpty()) {
          contents.add(contents.get(0));
        }
        break;
      case 6:
        if (!contents.isEmpty()) {
          contents.remove(random.nextInt(contents.size()));
        }
        break;
      default:
        Model other = new Model();
        other.id = randomId();
        other.parent = random.nextBoolean() ? null : randomId();
        other.contents.get(0).add(randomId());
        request.add(other);
    }
  }

  private List<SerializedClassifierInstance> randomCreatePartitionsRequest(String prefix) {
    List<SerializedClassifierInstance> nodes = randomTree(prefix, 1 + random.nextInt(5));
    switch (random.nextInt(6)) {
      case 0:
        nodes.get(0).setParentNodeID(randomId());
        break;
      case 1:
        nodes.get(nodes.size() - 1).addChild(CONTAINMENTS[0], randomId());
        break;
      case 2:
        nodes.add(pick(nodes));
        break;
      case 3:
        nodes.get(nodes.size() - 1).setParentNodeID(randomId());
        break;
      case 4:
        nodes.get(0).setID(randomId());
        break;
      default:
        // Left valid
    }
    return nodes;
  }

  private List<String> randomDeletePartitionsRequest() {
    List<String> partitions = server.listPartitionIDs(REPO);
    List<String> ids = new ArrayList<>();
    int count = 1 + random.nextInt(2);
    for (int i = 0; i < count; i++) {
      ids.add(random.nextInt(4) == 0 || partitions.isEmpty() ? randomId() : pick(partitions));
    }
    if (random.nextInt(5) == 0) {
      ids.add(ids.get(0));
    }
    return ids;
  }

  @Test
  public void theModelOfTheTestMatchesTheNodes() {
    // A sanity check of the helpers of this test
    random = new Random(1);
    List<SerializedClassifierInstance> tree = randomTree("n", 10);
    assertNull(tree.get(0).getParentNodeID());
    Set<String> contained = new HashSet<>();
    for (SerializedClassifierInstance node : tree) {
      contained.addAll(node.getChildren());
      contained.addAll(node.getAnnotations());
    }
    assertEquals(9, contained.size());
  }
}
