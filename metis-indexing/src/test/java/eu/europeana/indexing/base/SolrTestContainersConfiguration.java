package eu.europeana.indexing.base;

import java.io.IOException;
import java.util.Map;
import org.apache.solr.client.solrj.SolrServerException;
import org.apache.solr.client.solrj.impl.HttpJdkSolrClient;
import org.apache.solr.client.solrj.request.CollectionAdminRequest;
import org.apache.solr.client.solrj.request.ConfigSetAdminRequest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.solr.SolrContainer;
import org.testcontainers.utility.MountableFile;

public final class SolrTestContainersConfiguration {

  public static final String SOLR_COLLECTION_NAME = "solr_publish_test";
  private static final String CONFIG_SET = "metadata";
  private static final String ALIAS_PLUGIN = "searchcomponent-alias-1.0-SNAPSHOT.jar";
  private static final SolrContainer SOLR = new SolrContainer("solr:9.10.1-slim")
      .withZookeeper(true)
      .withCollection(SOLR_COLLECTION_NAME)
      .withCopyFileToContainer(MountableFile.forClasspathResource("solr/" + ALIAS_PLUGIN), "/opt/solr/lib/" + ALIAS_PLUGIN);

  static {
    SOLR.start();
    try (HttpJdkSolrClient adminClient = new HttpJdkSolrClient.Builder(solrUrl()).build()) {
      // Switch the collection to the complete ZooKeeper configset, as in production.
      new ConfigSetAdminRequest.Upload().setConfigSetName(CONFIG_SET)
          .setUploadFile(new ClassPathResource("solr/metadata.zip").getFile().toPath(), "application/octet-stream")
          .process(adminClient);
      CollectionAdminRequest.modifyCollection(SOLR_COLLECTION_NAME, Map.of("collection.configName", CONFIG_SET))
          .process(adminClient);
    } catch (IOException | SolrServerException exception) {
      throw new IllegalStateException("Could not configure Solr collection " + SOLR_COLLECTION_NAME, exception);
    }
  }

  private SolrTestContainersConfiguration() {
  }

  private static String solrUrl() {
    return "http://" + SOLR.getHost() + ":" + SOLR.getSolrPort() + "/solr";
  }

  public static String getZookeeperAddress() {
    return SOLR.getHost() + ":" + SOLR.getZookeeperPort();
  }

  public static void dynamicProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.data.solr.port", SOLR::getSolrPort);
    registry.add("spring.data.solr.host", SOLR::getHost);
    registry.add("metis.test.publish.solr.hosts", () -> solrUrl() + "/" + SOLR_COLLECTION_NAME);
  }
}
