package eu.europeana.indexing.base;

import com.mongodb.client.MongoDatabase;
import org.bson.Document;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.mongodb.MongoDBContainer;

public final class MongoTestContainersConfiguration {

  private static final MongoDBContainer MONGO = new MongoDBContainer("mongo:5.0.12").withReplicaSet();

  static {
    MONGO.start();
  }

  private MongoTestContainersConfiguration() {
  }

  public static String getReplicaSetUrl() {
    return MONGO.getReplicaSetUrl();
  }

  public static void clearDocuments(MongoDatabase database) {
    for (String collectionName : database.listCollectionNames()) {
      if (!collectionName.startsWith("system.")) {
        database.getCollection(collectionName).deleteMany(new Document());
      }
    }
  }

  public static void dynamicProperties(DynamicPropertyRegistry registry) {
    registry.add("mongo.application-name", () -> "mongo-testcontainer-test");
    registry.add("mongo.db", () -> "test");
    registry.add("mongo.tombstone.db", () -> "test_tombstone");
    registry.add("mongo.redirect.db", () -> "test_redirect");
    registry.add("mongo.hosts", MONGO::getHost);
    registry.add("mongo.port", MONGO::getFirstMappedPort);
  }
}
