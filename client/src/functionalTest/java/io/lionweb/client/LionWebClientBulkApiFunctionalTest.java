package io.lionweb.client;

import io.lionweb.LionWebVersion;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Runs the bulk API functional tests against lionweb-server with LionWeb 2023.1 repositories. */
@Testcontainers
public class LionWebClientBulkApiFunctionalTest extends AbstractLionWebClientBulkApiFunctionalTest {

  public LionWebClientBulkApiFunctionalTest() {
    super(LionWebVersion.v2023_1);
  }
}
