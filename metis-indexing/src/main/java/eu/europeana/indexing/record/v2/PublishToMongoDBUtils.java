package eu.europeana.indexing.record.v2;

import static eu.europeana.metis.network.ExternalRequestUtil.retryableExternalRequest;

import com.mongodb.MongoClientException;
import com.mongodb.MongoConfigurationException;
import com.mongodb.MongoIncompatibleDriverException;
import com.mongodb.MongoInternalException;
import com.mongodb.MongoInterruptedException;
import com.mongodb.MongoSecurityException;
import com.mongodb.MongoSocketException;
import com.mongodb.MongoWriteException;
import dev.morphia.Datastore;
import dev.morphia.query.filters.Filters;
import eu.europeana.corelib.solr.bean.impl.FullBeanImpl;
import eu.europeana.indexing.common.contract.RecordPersistence.ComputedDates;
import eu.europeana.indexing.exception.IndexerRelatedIndexingException;
import eu.europeana.indexing.exception.IndexingException;
import eu.europeana.indexing.exception.RecordRelatedIndexingException;
import eu.europeana.indexing.exception.SetupRelatedIndexingException;
import eu.europeana.indexing.record.v2.entity.FullBeanUpdater;
import eu.europeana.metis.mongo.dao.RecordDao;
import eu.europeana.metis.network.ExternalRequestUtil;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * This class provides utilities for publishing
 * {@link eu.europeana.corelib.definitions.edm.beans.FullBean} objects to a Mongo DB.
 */
final class PublishToMongoDBUtils {

  private static final String MONGO_SERVER_PUBLISH_ERROR = "Could not publish to Mongo server.";

  private static final String ABOUT_FIELD = "about";

  private static final Map<Class<?>, String> RETRY_EXCEPTIONS;

  static {
    final Map<Class<?>, String> exceptions = new HashMap<>(ExternalRequestUtil.UNMODIFIABLE_MAP_WITH_NETWORK_EXCEPTIONS);
    exceptions.put(MongoWriteException.class, "E11000 duplicate key error collection");
    RETRY_EXCEPTIONS = Map.copyOf(exceptions);
  }

  private PublishToMongoDBUtils() {
  }

  /**
   * This publishes a record to the provided Mongo DB connection.
   * @param recordDate The date that would represent the created/updated date of a record
   * @param createdDate The date that would represent the created date if the record already exists,
   * e.g. from a redirected record. Can be null (in which case <code>recordDate</code> would be used).
   * @param recordSupplier Creates a fresh record for each transaction attempt.
   * @param recordDao The Mongo DB connection.
   * @param preserveUpdateAndCreateTimesFromRdf This regulates whether we should preserve (use) the
   * updated and created dates that are set in the input record or if they should be recomputed
   * using any equivalent record that is currently in the database.
   * @return The dates that were used for the record.
   * @throws IndexingException which can be one of:
   * <ul>
   * <li>{@link IndexerRelatedIndexingException} In case an error occurred during publication.</li>
   * <li>{@link SetupRelatedIndexingException} in case an error occurred during indexing setup</li>
   * <li>{@link RecordRelatedIndexingException} in case an error occurred related to record
   * contents</li>
   * </ul>
   */
  static ComputedDates publishRecord(Date recordDate, Date createdDate,
      Supplier<FullBeanImpl> recordSupplier, RecordDao recordDao, boolean preserveUpdateAndCreateTimesFromRdf)
      throws IndexingException {
    try {
      return saveInTransaction(recordDate, createdDate, recordSupplier, recordDao, preserveUpdateAndCreateTimesFromRdf);
    } catch (MongoIncompatibleDriverException | MongoConfigurationException |
             MongoSecurityException e) {
      throw new SetupRelatedIndexingException(MONGO_SERVER_PUBLISH_ERROR, e);
    } catch (MongoSocketException | MongoClientException | MongoInternalException |
             MongoInterruptedException e) {
      throw new IndexerRelatedIndexingException(MONGO_SERVER_PUBLISH_ERROR, e);
    } catch (RuntimeException e) {
      throw new RecordRelatedIndexingException(MONGO_SERVER_PUBLISH_ERROR, e);
    }
  }

  private static ComputedDates saveInTransaction(Date recordDate, Date createdDate, Supplier<FullBeanImpl> recordSupplier,
      RecordDao recordDao, boolean preserveUpdateAndCreateTimesFromRdf) {
    // Retry competing upserts and network failures with a new transaction, never an individual write.
    return retryableExternalRequest(() -> recordDao.withTransaction(transactionalRecordDao -> {
      // The driver can also replay this callback after a write conflict. Updaters mutate the input.
      final FullBeanImpl savedFullBean = new FullBeanUpdater(preserveUpdateAndCreateTimesFromRdf)
          .update(recordSupplier.get(), recordDate, createdDate, transactionalRecordDao);
      return new ComputedDates(savedFullBean.getTimestampUpdated(), savedFullBean.getTimestampCreated());
    }), RETRY_EXCEPTIONS);
  }

  static FullBeanImpl findRecord(Datastore datastore, String rdfAbout) {
    return datastore.find(FullBeanImpl.class).filter(Filters.eq(ABOUT_FIELD, rdfAbout)).first();
  }

  static boolean removeRecord(RecordDao recordDao, String rdfAbout) {
    final Boolean removed = recordDao.withTransaction(transactionalRecordDao -> {
      final Datastore transactionalDatastore = transactionalRecordDao.getDatastore();
      final FullBeanImpl fullBean = findRecord(transactionalDatastore, rdfAbout);
      if (fullBean == null) {
        return false;
      }
      transactionalDatastore.delete(fullBean);
      fullBean.getAggregations().forEach(transactionalDatastore::delete);
      transactionalDatastore.delete(fullBean.getEuropeanaAggregation());
      fullBean.getProvidedCHOs().forEach(transactionalDatastore::delete);
      fullBean.getProxies().forEach(transactionalDatastore::delete);
      return true;
    });
    return Boolean.TRUE.equals(removed);
  }
}
