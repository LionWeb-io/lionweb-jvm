package io.lionweb.serialization.data;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

public class SerializedPropertyValueCacheTest {

  @Test
  public void cacheIsBounded() {
    MetaPointer mp1 = MetaPointer.get("L", "1.0", "BoundedK1");
    MetaPointer mp2 = MetaPointer.get("L", "1.0", "BoundedK2");
    int distinctValues = SerializedPropertyValue.CACHE_SIZE * 8;
    for (int i = 0; i < distinctValues; i++) {
      String value = "value " + i;
      SerializedPropertyValue v1 = SerializedPropertyValue.get(mp1, value);
      SerializedPropertyValue v2 = SerializedPropertyValue.get(mp2, value);
      assertSame(mp1, v1.getMetaPointer());
      assertEquals(value, v1.getValue());
      assertSame(mp2, v2.getMetaPointer());
      assertEquals(value, v2.getValue());
    }
    assertTrue(
        SerializedPropertyValue.cachedInstancesCount() <= SerializedPropertyValue.CACHE_SIZE);
  }

  @Test
  public void collidingValuesAreNeverConfused() {
    MetaPointer mp = MetaPointer.get("L", "1.0", "CollidingK");
    // Many more values than slots: many of them share a slot
    for (int round = 0; round < 2; round++) {
      for (int i = 0; i < SerializedPropertyValue.CACHE_SIZE * 4; i++) {
        String value = Integer.toString(i);
        SerializedPropertyValue spv = SerializedPropertyValue.get(mp, value);
        assertSame(mp, spv.getMetaPointer());
        assertEquals(value, spv.getValue());
        assertEquals(SerializedPropertyValue.get(mp, new String(value)), spv);
      }
    }
  }

  @Test
  public void repeatedValuesAreShared() {
    MetaPointer mp = MetaPointer.get("L", "1.0", "RepeatedK");
    SerializedPropertyValue first = SerializedPropertyValue.get(mp, "false");
    // A different String instance with the same content
    SerializedPropertyValue second = SerializedPropertyValue.get(mp, new String("false"));
    assertSame(first, second);
  }

  @Test
  public void nullAndLargeValuesAreNotShared() {
    MetaPointer mp = MetaPointer.get("L", "1.0", "NotSharedK");
    assertNotSame(SerializedPropertyValue.get(mp, null), SerializedPropertyValue.get(mp, null));
    assertEquals(SerializedPropertyValue.get(mp, null), SerializedPropertyValue.get(mp, null));
    assertNull(SerializedPropertyValue.get(mp, null).getValue());

    String large = new String(new char[200]).replace('\0', 'X');
    assertNotSame(SerializedPropertyValue.get(mp, large), SerializedPropertyValue.get(mp, large));
    assertEquals(SerializedPropertyValue.get(mp, large), SerializedPropertyValue.get(mp, large));
  }

  @Test
  public void nullMetaPointerIsSupported() {
    SerializedPropertyValue spv = SerializedPropertyValue.get(null, "abc");
    assertNull(spv.getMetaPointer());
    assertEquals("abc", spv.getValue());
    assertEquals(spv, SerializedPropertyValue.get(null, "abc"));
    assertNotEquals(spv, SerializedPropertyValue.get(MetaPointer.get("L", "1.0", "K"), "abc"));
  }
}
