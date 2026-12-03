package io.lionweb.client.delta;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;
import io.lionweb.client.delta.messages.AdditionalInfo;
import io.lionweb.client.delta.messages.BaseDeltaEvent;
import io.lionweb.client.delta.messages.DeltaCommand;
import io.lionweb.client.delta.messages.DeltaEvent;
import io.lionweb.client.delta.messages.commands.ChangeClassifier;
import io.lionweb.client.delta.messages.commands.CompositeCommand;
import io.lionweb.client.delta.messages.commands.properties.AddProperty;
import io.lionweb.client.delta.messages.commands.properties.ChangeProperty;
import io.lionweb.client.delta.messages.events.CompositeEvent;
import io.lionweb.client.delta.messages.events.NoOp;
import io.lionweb.client.delta.messages.events.properties.PropertyChanged;
import io.lionweb.client.delta.messages.queries.participations.SignOnRequest;
import io.lionweb.client.delta.messages.queries.participations.SignOnResponse;
import io.lionweb.client.delta.messages.queries.subscriptions.SubscribeToPartitionContentsResponse;
import io.lionweb.language.Concept;
import io.lionweb.language.Containment;
import io.lionweb.language.Language;
import io.lionweb.language.LionCoreBuiltins;
import io.lionweb.language.Property;
import io.lionweb.model.impl.DynamicNode;
import io.lionweb.serialization.data.MetaPointer;
import io.lionweb.serialization.data.SerializationChunk;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Verifies how the DeltaClient exposes additional infos: attaching them to the commands it sends
 * and reporting the ones of the events it receives.
 */
public class DeltaClientAdditionalInfosTest {

  private static final Language LANG = new Language("InfoLang", "info-lang", "info-key", "1");
  private static final Concept ROOT = new Concept(LANG, "Root", "root-id", "root-key");
  private static final Concept ITEM = new Concept(LANG, "Item", "item-id", "item-key");
  private static final Property NAME =
      Property.createOptional("name", LionCoreBuiltins.getString(), "name-id");
  private static final Containment ITEMS = Containment.createMultiple("items", ITEM, "items-id");

  static {
    LANG.addElement(ROOT);
    LANG.addElement(ITEM);
    ROOT.setPartition(true);
    NAME.setKey("name-key");
    ITEMS.setKey("items-key");
    ITEM.addFeature(NAME);
    ROOT.addFeature(ITEMS);
  }

  private static final MetaPointer NAME_MP = NAME.toMetaPointer();

  private final List<DeltaCommand> commands = new ArrayList<>();
  private final List<DeltaEvent> eventsWithInfos = new ArrayList<>();
  private DeltaClient client;
  private DynamicNode item;

  @BeforeEach
  public void setup() {
    InMemoryDeltaChannel channel = new InMemoryDeltaChannel();
    channel.registerQueryReceiver(
        query -> {
          if (query instanceof SignOnRequest) {
            return new SignOnResponse(query.queryId, "participation-1");
          }
          return new SubscribeToPartitionContentsResponse(query.queryId, new SerializationChunk());
        });
    channel.registerCommandReceiver((participationId, command) -> commands.add(command));
    client =
        new DeltaClient(channel, "client", "repo") {
          @Override
          protected void onAdditionalInfos(@NotNull DeltaEvent event) {
            eventsWithInfos.add(event);
          }
        };
    client.registerLanguage(LANG);
    client.sendSignOnRequest();
    DynamicNode root = new DynamicNode("root", ROOT);
    item = new DynamicNode("item", ITEM);
    root.addChild(ITEMS, item);
    client.monitorPartition(root);
  }

  private static AdditionalInfo info(String kind, boolean distribute) {
    JsonObject data = new JsonObject();
    data.addProperty("key", "value");
    return new AdditionalInfo(kind, distribute, kind + " message", data);
  }

  private static List<String> kinds(List<AdditionalInfo> infos) {
    return infos.stream().map(info -> info.kind).collect(Collectors.toList());
  }

  @Test
  public void additionalInfosAreAttachedToTheCommandsSentWithinTheAction() {
    client.sendChangeClassifierCommand("item", ROOT.toMetaPointer());
    client.withCommandAdditionalInfos(
        List.of(info("Outer", true)),
        () -> {
          // A command sent explicitly
          client.sendChangeClassifierCommand("item", ITEM.toMetaPointer());
          client.withCommandAdditionalInfos(
              List.of(info("Inner", false)),
              // A command describing a local change
              () -> item.setPropertyValue(NAME, "renamed"));
        });
    client.sendChangeClassifierCommand("item", ROOT.toMetaPointer());

    assertEquals(4, commands.size());
    assertEquals(List.of(), kinds(commands.get(0).additionalInfos));
    assertInstanceOf(ChangeClassifier.class, commands.get(1));
    assertEquals(List.of("Outer"), kinds(commands.get(1).additionalInfos));
    assertTrue(commands.get(1).additionalInfos.get(0).distribute);
    assertInstanceOf(AddProperty.class, commands.get(2));
    assertEquals(List.of("Outer", "Inner"), kinds(commands.get(2).additionalInfos));
    assertEquals(List.of(), kinds(commands.get(3).additionalInfos));
  }

  @Test
  public void additionalInfosOfACompositeCommandAreAttachedToItOnly() {
    client.withCommandAdditionalInfos(
        List.of(info("I", true)),
        () ->
            client.sendCompositeCommand(
                List.of(id -> new ChangeProperty(id, "item", NAME_MP, "renamed"))));
    CompositeCommand composite = assertInstanceOf(CompositeCommand.class, commands.get(0));
    assertEquals(List.of("I"), kinds(composite.additionalInfos));
    assertEquals(List.of(), kinds(composite.parts.get(0).additionalInfos));
  }

  @Test
  public void theAdditionalInfosOfTheEventsReceivedAreReported() {
    client.receiveEvent(new NoOp(1));
    assertEquals(List.of(), eventsWithInfos);

    PropertyChanged changed = new PropertyChanged(2, "item", NAME_MP, "renamed", null);
    changed.additionalInfos.add(info("Changed", false));
    client.receiveEvent(changed);
    assertEquals(List.of(changed), eventsWithInfos);
    assertEquals("renamed", item.getPropertyValue(NAME));

    NoOp part = new NoOp(4);
    part.additionalInfos.add(info("Part", false));
    List<BaseDeltaEvent<?>> parts = new ArrayList<>();
    parts.add(part);
    CompositeEvent composite = new CompositeEvent(3, parts);
    composite.additionalInfos.add(info("Composite", false));
    client.receiveEvent(composite);
    assertEquals(List.of(changed, composite, part), eventsWithInfos);
    assertEquals(4, client.getLastSequenceNumber());
  }
}
