package eu.europeana.indexing.record.v2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mongodb.MongoWriteException;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import dev.morphia.mapping.lazy.proxy.ReferenceException;
import eu.europeana.corelib.solr.bean.impl.FullBeanImpl;
import eu.europeana.corelib.solr.entity.AggregationImpl;
import eu.europeana.corelib.solr.entity.EuropeanaAggregationImpl;
import eu.europeana.corelib.solr.entity.ProvidedCHOImpl;
import eu.europeana.corelib.solr.entity.ProxyImpl;
import eu.europeana.indexing.base.IndexingTestUtils;
import eu.europeana.indexing.base.MongoTestContainersConfiguration;
import eu.europeana.indexing.exception.IndexerRelatedIndexingException;
import eu.europeana.metis.mongo.dao.RecordDao;
import eu.europeana.metis.utils.DepublicationReason;
import java.util.ArrayList;
import java.util.List;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TombstonePersistenceV2IT {

  private static final String RDF_ABOUT = "/50/_providedCHO_NL_BwdADRKF_2_62_7";
  private static final String RDF_RECORD = IndexingTestUtils.getResourceFileContent("europeana_record_to_sample_index_rdf.xml");

  private static final int DOCUMENT_VALIDATION_FAILURE = 121;

  private MongoClient mongoClient;
  private MongoDatabase mongoDatabase;
  private RecordDao recordDao;
  private TombstonePersistenceV2 persistence;

  @BeforeEach
  void setUp() {
    mongoClient = MongoClients.create(MongoTestContainersConfiguration.getReplicaSetUrl());
    mongoDatabase = mongoClient.getDatabase("tombstoneTest");
    MongoTestContainersConfiguration.clearDocuments(mongoDatabase);
    recordDao = new RecordDao(mongoClient, mongoDatabase.getName());
    persistence = new TombstonePersistenceV2(recordDao, null);
  }

  @AfterEach
  void tearDown() {
    mongoClient.close();
  }

  @Test
  void savesAndRemovesTombstoneWithOwnedReferences() throws Exception {
    persistence.saveTombstone(RDF_RECORD, DepublicationReason.GENERIC);
    assertCompleteTombstone();

    assertTrue(persistence.removeTombstone(RDF_ABOUT));
    assertNoOwnedDocuments();
    assertFalse(persistence.removeTombstone(RDF_ABOUT));
  }

  @Test
  void rollsBackRemovalWhenProxyIsMissing() throws Exception {
    persistence.saveTombstone(RDF_RECORD, DepublicationReason.GENERIC);
    final MongoCollection<Document> proxyCollection = mongoDatabase.getCollection(collectionName(ProxyImpl.class));
    final List<Document> proxies = proxyCollection.find().into(new ArrayList<>());
    assertFalse(proxies.isEmpty());
    proxyCollection.deleteMany(new Document());

    final IndexerRelatedIndexingException indexerRelatedIndexingException = assertThrows(IndexerRelatedIndexingException.class,
        () -> persistence.removeTombstone(RDF_ABOUT));

    assertInstanceOf(ReferenceException.class, indexerRelatedIndexingException.getCause());
    // Restore only the missing proxies so Morphia can resolve the full record.
    proxyCollection.insertMany(proxies);
    assertCompleteTombstone();
  }

  @Test
  void saveFailsWhenEuropeanaAggregationIsMissing() throws Exception {
    persistence.saveTombstone(RDF_RECORD, DepublicationReason.GENERIC);
    final String aggregationCollection = collectionName(EuropeanaAggregationImpl.class);
    final String rootCollection = collectionName(FullBeanImpl.class);
    final Document originalRoot = mongoDatabase.getCollection(rootCollection).find().first();
    assertNotNull(originalRoot);
    assertEquals(1, mongoDatabase.getCollection(aggregationCollection).deleteMany(new Document()).getDeletedCount());

    final IndexerRelatedIndexingException failure = assertThrows(IndexerRelatedIndexingException.class,
        () -> persistence.saveTombstone(RDF_RECORD, DepublicationReason.BROKEN_MEDIA_LINKS));

    assertInstanceOf(ReferenceException.class, failure.getCause().getCause());
    assertEquals(originalRoot, mongoDatabase.getCollection(rootCollection).find().first());
    assertEquals(0, mongoDatabase.getCollection(aggregationCollection).countDocuments());
  }

  @Test
  void replacesTombstoneWithoutDuplicatingReferences() throws Exception {
    persistence.saveTombstone(RDF_RECORD, DepublicationReason.GENERIC);
    persistence.saveTombstone(RDF_RECORD, DepublicationReason.BROKEN_MEDIA_LINKS);

    final FullBeanImpl tombstone = assertCompleteTombstone();
    assertEquals(1, mongoDatabase.getCollection(collectionName(FullBeanImpl.class)).countDocuments());
    assertEquals(1, mongoDatabase.getCollection(collectionName(EuropeanaAggregationImpl.class)).countDocuments());
    assertEquals(DepublicationReason.BROKEN_MEDIA_LINKS.getUrl(),
        tombstone.getEuropeanaAggregation().getChangeLog().getFirst().getContext());
    assertTrue(persistence.removeTombstone(RDF_ABOUT));
    assertNoOwnedDocuments();
  }

  @Test
  void rollsBackReplacementWhenRootWriteFails() throws Exception {
    persistence.saveTombstone(RDF_RECORD, DepublicationReason.GENERIC);

    final MongoCollection<Document> rootCollection = mongoDatabase.getCollection(collectionName(FullBeanImpl.class));
    final Document originalRoot = rootCollection.find().first();
    assertNotNull(originalRoot);
    originalRoot.put("title", List.of("originalTitle"));
    rootCollection.replaceOne(new Document("about", RDF_ABOUT), originalRoot);

    assertRootWriteRejected(DepublicationReason.BROKEN_MEDIA_LINKS);
    assertEquals(originalRoot, rootCollection.find().first());

    final FullBeanImpl tombstone = assertCompleteTombstone();
    assertEquals(DepublicationReason.GENERIC.getUrl(),
        tombstone.getEuropeanaAggregation().getChangeLog().getFirst().getContext());
  }

  @Test
  void rollsBackCreationWhenRootWriteFails() {
    assertRootWriteRejected(DepublicationReason.GENERIC);
    assertNoOwnedDocuments();
  }

  private FullBeanImpl assertCompleteTombstone() {
    final FullBeanImpl tombstone = persistence.getTombstone(RDF_ABOUT);
    assertNotNull(tombstone);
    assertNotNull(tombstone.getEuropeanaAggregation());
    assertFalse(tombstone.getAggregations().isEmpty());
    assertFalse(tombstone.getProvidedCHOs().isEmpty());
    assertFalse(tombstone.getProxies().isEmpty());
    return tombstone;
  }

  private void assertRootWriteRejected(DepublicationReason depublicationReason) {
    // Reject the root write after the referenced entities have been written
    // so the test can verify that the transaction rolls back those changes.
    rejectWritesForTestRecord();
    try {
      final IndexerRelatedIndexingException indexingException = assertThrows(IndexerRelatedIndexingException.class,
          () -> persistence.saveTombstone(RDF_RECORD, depublicationReason));
      final MongoWriteException mongoWriteException =
          assertInstanceOf(MongoWriteException.class, indexingException.getCause().getCause());
      assertEquals(DOCUMENT_VALIDATION_FAILURE, mongoWriteException.getError().getCode());
    } finally {
      clearRootValidator();
    }
  }

  private void rejectWritesForTestRecord() {
    final String rootCollection = collectionName(FullBeanImpl.class);
    final Bson validator = Filters.ne("about", RDF_ABOUT);
    mongoDatabase.runCommand(new Document("collMod", rootCollection).append("validator", validator));
  }

  private void clearRootValidator() {
    final String rootCollection = collectionName(FullBeanImpl.class);
    mongoDatabase.runCommand(new Document("collMod", rootCollection).append("validator", new Document()));
  }

  private String collectionName(Class<?> entityType) {
    return recordDao.getDatastore().getCollection(entityType).getNamespace().getCollectionName();
  }

  private void assertNoOwnedDocuments() {
    for (Class<?> entityType : List.of(FullBeanImpl.class, AggregationImpl.class, EuropeanaAggregationImpl.class,
        ProvidedCHOImpl.class, ProxyImpl.class)) {
      final String collection = collectionName(entityType);
      assertEquals(0, mongoDatabase.getCollection(collection).countDocuments(), collection);
    }
  }
}
