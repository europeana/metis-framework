package eu.europeana.indexing.record.v2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import eu.europeana.corelib.definitions.edm.beans.FullBean;
import eu.europeana.corelib.definitions.edm.entity.PersistentIdentifier;
import eu.europeana.indexing.IndexerPreprocessor;
import eu.europeana.indexing.IndexingProperties;
import eu.europeana.indexing.base.IndexingTestUtils;
import eu.europeana.indexing.base.MongoTestContainersConfiguration;
import eu.europeana.indexing.exception.IndexingException;
import eu.europeana.indexing.tiers.TierCalculationMode;
import eu.europeana.metis.mongo.dao.RecordDao;
import eu.europeana.metis.schema.convert.RdfConversionUtils;
import eu.europeana.metis.schema.convert.SerializationException;
import eu.europeana.metis.schema.jibx.RDF;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MongoIndexerIT {

  private MongoClient mongoClient;
  private RecordPersistenceV2 recordPersistence;
  private RecordDao recordDao;

  @BeforeEach
  void setup() {
    mongoClient = MongoClients.create(MongoTestContainersConfiguration.getReplicaSetUrl());
    MongoTestContainersConfiguration.clearDocuments(mongoClient.getDatabase("mongoIndexerTest"));
    recordDao = new RecordDao(mongoClient, "mongoIndexerTest");
    recordPersistence = new RecordPersistenceV2(recordDao);
  }

  @AfterEach
  void close() {
    mongoClient.close();
  }

  @Test
  void rejectsNullRdf() {
    final NullPointerException nullRecordException = assertThrows(NullPointerException.class, () -> recordPersistence.saveRecord((RDF) null));
    assertEquals("record is null", nullRecordException.getMessage());
  }

  @Test
  void savesPreprocessedRdf() throws IndexingException, SerializationException {
    final RdfConversionUtils conversionUtils = new RdfConversionUtils();
    final RDF inputRdf = conversionUtils.convertStringToRdf(
        IndexingTestUtils.getResourceFileContent("europeana_record_to_sample_index_rdf.xml"));
    final IndexingProperties indexingProperties = new IndexingProperties(Date.from(Instant.now()),
        true, List.of(), true, TierCalculationMode.OVERWRITE);
    IndexerPreprocessor.preprocessRecord(inputRdf, indexingProperties);
    recordPersistence.saveRecord(inputRdf);

    assertIndexedRecord("/50/_providedCHO_NL_BwdADRKF_2_62_7");
  }

  @Test
  void repeatedStringSaveUpdatesOneRecordAndRemovalIsIdempotent() throws IndexingException {
    final String stringRdfRecord = IndexingTestUtils.getResourceFileContent("europeana_record_to_sample_index_string.xml");

    recordPersistence.saveRecord(stringRdfRecord);

    final String recordAbout = "/50/_providedCHO_NL_BwdADRKF_2_126_10";
    assertIndexedRecord(recordAbout);
    recordPersistence.saveRecord(stringRdfRecord);
    assertIndexedRecord(recordAbout);
    assertTrue(recordPersistence.removeRecord(recordAbout));
    assertFalse(recordPersistence.removeRecord(recordAbout));
    assertTrue(recordDao.getRecord(recordAbout).isEmpty());
  }

  @Test
  void indexRecordWithPersistentIdentifier() throws IndexingException {
    final String stringRdfRecord = IndexingTestUtils.getResourceFileContent("europeana_record_to_sample_pid_index_rdf.xml");

    recordPersistence.saveRecord(stringRdfRecord);

    final FullBean fullBean = assertIndexedRecord("/12148/ivrla:3827");
    assertEquals(Set.of("ark:/12148/bpt6k279983", "ark:/12148/bpt6k279984"),
        fullBean.getPersistentIdentifiers().stream().map(PersistentIdentifier::getValue).collect(Collectors.toSet()));
  }

  private FullBean assertIndexedRecord(String expectedId) {
    final FullBean fullBean = recordDao.getRecord(expectedId).orElseThrow();
    assertNotNull(fullBean.getEuropeanaAggregation());
    assertEquals(expectedId, fullBean.getAbout());
    return fullBean;
  }
}
