package eu.europeana.indexing.record.v2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.mongodb.MongoException;
import com.mongodb.MongoWriteException;
import com.mongodb.ServerAddress;
import com.mongodb.WriteError;
import eu.europeana.corelib.solr.bean.impl.FullBeanImpl;
import eu.europeana.indexing.base.IndexingTestUtils;
import eu.europeana.indexing.exception.IndexerRelatedIndexingException;
import eu.europeana.indexing.exception.RecordRelatedIndexingException;
import eu.europeana.indexing.record.v2.property.MongoPropertyUpdater;
import eu.europeana.indexing.record.v2.property.MongoPropertyUpdaterFactory;
import eu.europeana.metis.mongo.dao.RecordDao;
import eu.europeana.metis.utils.DepublicationReason;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import org.bson.BsonDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

class TombstonePersistenceV2Test {

  private static final String RDF_RECORD = IndexingTestUtils.getResourceFileContent("europeana_record_to_sample_index_rdf.xml");

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void retriesTransactionAfterNetworkTimeout(boolean unknownCommitResult) throws Exception {
    final MongoException networkTimeout = new MongoException("networkTimeout", new SocketTimeoutException());
    if (unknownCommitResult) {
      networkTimeout.addLabel(MongoException.UNKNOWN_TRANSACTION_COMMIT_RESULT_LABEL);
    }
    assertTransactionRetried(networkTimeout);
  }

  @Test
  void retriesTransactionAfterDuplicateKeyError() throws Exception {
    final WriteError duplicateKey = new WriteError(11000, "E11000 duplicate key error collection: agent", new BsonDocument());
    assertTransactionRetried(new MongoWriteException(duplicateKey, new ServerAddress(), Set.of()));
  }

  private void assertTransactionRetried(MongoException mongoException) throws Exception {
    final RecordDao recordDao = mock(RecordDao.class);
    when(recordDao.withTransaction(any())).thenThrow(mongoException).thenReturn(null);

    try (TombstonePersistenceV2 tombstonePersistenceV2 = new TombstonePersistenceV2(recordDao, null)) {
      tombstonePersistenceV2.saveTombstone(RDF_RECORD, DepublicationReason.GENERIC);
    }

    verify(recordDao, times(2)).withTransaction(any());
  }

  @Test
  void createsFreshTombstoneWhenTransactionCallbackIsReplayed() throws Exception {
    final RecordDao recordDao = mock(RecordDao.class);
    final RecordDao transactionalRecordDao = mock(RecordDao.class);
    when(recordDao.withTransaction(any())).thenAnswer(invocation -> {
      final Function<RecordDao, ?> transaction = invocation.getArgument(0);
      transaction.apply(transactionalRecordDao);
      return transaction.apply(transactionalRecordDao);
    });

    final ArgumentCaptor<FullBeanImpl> tombstoneCaptor = ArgumentCaptor.forClass(FullBeanImpl.class);
    final MongoPropertyUpdater<FullBeanImpl> propertyUpdater = mock();
    when(propertyUpdater.applyOperations()).thenReturn(new FullBeanImpl());
    try (MockedStatic<MongoPropertyUpdaterFactory> updaterFactory = mockStatic(MongoPropertyUpdaterFactory.class);
        TombstonePersistenceV2 tombstonePersistenceV2 = new TombstonePersistenceV2(recordDao, null)) {
      updaterFactory.when(() -> MongoPropertyUpdaterFactory.createForObjectWithAbout(
          tombstoneCaptor.capture(), eq(transactionalRecordDao), eq(FullBeanImpl.class), any(), any()))
          .thenReturn(propertyUpdater);

      tombstonePersistenceV2.saveTombstone(RDF_RECORD, DepublicationReason.GENERIC);
    }

    final List<FullBeanImpl> tombstones = tombstoneCaptor.getAllValues();
    assertEquals(2, tombstones.size());
    assertNotSame(tombstones.getFirst(), tombstones.getLast());
  }

  @Test
  void unknownCommitLabelAloneDoesNotTriggerRetry() throws Exception {
    final RecordDao recordDao = mock(RecordDao.class);
    final MongoException mongoException = new MongoException("commitFailure");
    mongoException.addLabel(MongoException.UNKNOWN_TRANSACTION_COMMIT_RESULT_LABEL);
    when(recordDao.withTransaction(any())).thenThrow(mongoException).thenReturn(null);

    try (TombstonePersistenceV2 tombstonePersistenceV2 = new TombstonePersistenceV2(recordDao, null)) {
      final IndexerRelatedIndexingException failure = assertThrows(IndexerRelatedIndexingException.class,
          () -> tombstonePersistenceV2.saveTombstone(RDF_RECORD, DepublicationReason.GENERIC));
      final RecordRelatedIndexingException publishFailure =
          assertInstanceOf(RecordRelatedIndexingException.class, failure.getCause());
      assertSame(mongoException, publishFailure.getCause());
    }

    verify(recordDao).withTransaction(any());
  }
}
