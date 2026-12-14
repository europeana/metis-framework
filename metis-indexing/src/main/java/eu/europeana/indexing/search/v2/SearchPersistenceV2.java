package eu.europeana.indexing.search.v2;

import static eu.europeana.metis.network.ExternalRequestUtil.retryableExternalRequestForNetworkExceptions;
import static eu.europeana.metis.network.ExternalRequestUtil.retryableExternalRequestForNetworkExceptionsThrowing;

import eu.europeana.corelib.solr.bean.impl.FullBeanImpl;
import eu.europeana.indexing.common.contract.QueryableSearchPersistence;
import eu.europeana.indexing.exception.IndexerRelatedIndexingException;
import eu.europeana.indexing.exception.IndexingException;
import eu.europeana.indexing.exception.PublishToSolrIndexingException;
import eu.europeana.indexing.exception.RecordRelatedIndexingException;
import eu.europeana.indexing.exception.SetupRelatedIndexingException;
import eu.europeana.indexing.common.fullbean.RdfToFullBeanConverter;
import eu.europeana.indexing.common.persistence.solr.v2.SolrV2Field;
import eu.europeana.indexing.utils.RDFDeserializer;
import eu.europeana.indexing.utils.RdfWrapper;
import eu.europeana.indexing.utils.RecordUtils;
import eu.europeana.metis.schema.jibx.RDF;
import eu.europeana.metis.solr.client.CompoundSolrClient;
import eu.europeana.metis.solr.connection.SolrClientProvider;
import eu.europeana.metis.utils.CommonStringValues;
import java.io.IOException;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TimeZone;
import org.apache.solr.client.solrj.SolrClient;
import org.apache.solr.client.solrj.SolrRequest.METHOD;
import org.apache.solr.client.solrj.SolrServerException;
import org.apache.solr.client.solrj.response.QueryResponse;
import org.apache.solr.client.solrj.util.ClientUtils;
import org.apache.solr.common.SolrDocument;
import org.apache.solr.common.SolrDocumentList;
import org.apache.solr.common.SolrInputDocument;
import org.apache.solr.common.params.MapSolrParams;

/**
 * This class implements search persistence using the record Solr V2.
 */
public class SearchPersistenceV2
    implements QueryableSearchPersistence<SolrDocument, SolrDocumentList> {

  private static final String SOLR_SERVER_PUBLISH_ERROR = "Could not publish to Solr server.";
  private static final String SOLR_SERVER_PUBLISH_RETRY_ERROR = "Could not publish to Solr server after retry.";
  private static final String SOLR_SERVER_SEARCH_ERROR = "Could not search Solr server.";

  private static final String NULL_RECORD_MESSAGE = "record is null";

  private final CompoundSolrClient solrClientToClose;
  private final SolrClient solrClient;
  private final RDFDeserializer rdfDeserializer = new RDFDeserializer();

  /**
   * Constructor.
   *
   * @param solrClientProvider Provider for searchable persistence. Clients that are provided from
   *                           this object will be closed when this instance's {@link #close()}
   *                           method is called.
   * @throws SetupRelatedIndexingException In the case of setup issues.
   */
  public SearchPersistenceV2(SolrClientProvider<SetupRelatedIndexingException> solrClientProvider)
      throws SetupRelatedIndexingException {
    this.solrClientToClose = solrClientProvider.createSolrClient();
    this.solrClient = solrClientToClose.getSolrClient();
  }

  /**
   * Constructor.
   *
   * @param solrClient The searchable persistence. Note: this instance will not take responsibility
   *                   for closing this client.
   */
  public SearchPersistenceV2(SolrClient solrClient) {
    this.solrClientToClose = null;
    this.solrClient = solrClient;
  }

  @Override
  public SolrDocumentList search(Map<String, String> queryParamMap)
      throws IndexerRelatedIndexingException {
    final MapSolrParams queryParams = new MapSolrParams(queryParamMap);
    final QueryResponse response;
    try {
      response = retryableExternalRequestForNetworkExceptionsThrowing(
          () -> solrClient.query(queryParams, METHOD.POST));
    } catch (Exception e) {
      throw new IndexerRelatedIndexingException(SOLR_SERVER_SEARCH_ERROR, e);
    }
    return response.getResults();
  }

  @Override
  public void saveRecord(String rdfRecord) throws IndexingException {
    Objects.requireNonNull(rdfRecord, NULL_RECORD_MESSAGE);
    saveRecord(rdfDeserializer.convertToRdf(rdfRecord));
  }

  @Override
  public void saveRecord(RDF rdfRecord) throws IndexingException {
    Objects.requireNonNull(rdfRecord, NULL_RECORD_MESSAGE);
    saveRecord(new RdfWrapper(rdfRecord), false, null);
  }

  @Override
  public void saveRecord(RdfWrapper rdfRecord, boolean preserveUpdateAndCreateTimesFromRdf,
      Date updatedDate) throws IndexingException {
    Objects.requireNonNull(rdfRecord, NULL_RECORD_MESSAGE);
    final FullBeanImpl fullBean = convertRDFToFullBean(rdfRecord);
    if (!preserveUpdateAndCreateTimesFromRdf) {
      Date createdDate;
      if (rdfRecord.getAbout() == null) {
        createdDate = updatedDate;
      } else {
        final String solrQuery = String.format("%s:\"%s\"", SolrV2Field.EUROPEANA_ID,
            ClientUtils.escapeQueryChars(rdfRecord.getAbout()));
        final Map<String, String> queryParamMap = new HashMap<>();
        queryParamMap.put("q", solrQuery);
        queryParamMap.put("fl", SolrV2Field.TIMESTAMP_CREATED + "," + SolrV2Field.EUROPEANA_ID);
        SolrDocumentList solrDocuments = search(queryParamMap);
        createdDate = (Date) solrDocuments.stream()
            .map(document -> document.getFieldValue(SolrV2Field.TIMESTAMP_CREATED.toString()))
            .toList().stream().findFirst().orElse(updatedDate);
      }
      RecordUtils.setUpdateAndCreateTime(fullBean, updatedDate, createdDate);
    }
    saveRecord(rdfRecord, fullBean);
  }

  @Override
  public void saveRecord(RdfWrapper rdfWrapper, Date updatedDate, Date createdDate)
      throws IndexingException {
    Objects.requireNonNull(rdfWrapper, "rdfWrapper is null");
    final FullBeanImpl fullBean = convertRDFToFullBean(rdfWrapper);
    RecordUtils.setUpdateAndCreateTime(fullBean, updatedDate, createdDate);
    saveRecord(rdfWrapper, fullBean);
  }

  private void saveRecord(RdfWrapper rdf, FullBeanImpl savedFullBean)
      throws RecordRelatedIndexingException {
    try {
      retryableExternalRequestForNetworkExceptions(() -> {
        try {
          publishToSolr(rdf, savedFullBean);
        } catch (IndexingException e) {
          throw new PublishToSolrIndexingException(SOLR_SERVER_PUBLISH_ERROR, e);
        }
        return null;
      });
    } catch (RuntimeException e) {
      throw new RecordRelatedIndexingException(SOLR_SERVER_PUBLISH_RETRY_ERROR, e);
    }
  }

  private FullBeanImpl convertRDFToFullBean(RdfWrapper rdf) {
    final RdfToFullBeanConverter fullBeanConverter = new RdfToFullBeanConverter();
    return fullBeanConverter.convertRdfToFullBean(rdf);
  }

  private void publishToSolr(RdfWrapper rdfWrapper, FullBeanImpl fullBean) throws IndexingException {

    // Create Solr document.
    final SolrDocumentPopulator documentPopulator = new SolrDocumentPopulator();
    final SolrInputDocument document = new SolrInputDocument();
    documentPopulator.populateWithProperties(document, fullBean);
    documentPopulator.populateWithFacets(document, rdfWrapper);
    documentPopulator.populateWithDateRanges(document, rdfWrapper);

    // Save Solr document.
    try {
      solrClient.add(document);
    } catch (IOException e) {
      throw new IndexerRelatedIndexingException(SOLR_SERVER_PUBLISH_ERROR, e);
    } catch (SolrServerException | RuntimeException e) {
      throw new RecordRelatedIndexingException(SOLR_SERVER_PUBLISH_ERROR, e);
    }
  }

  @Override
  public void removeRecord(String rdfAbout) throws IndexerRelatedIndexingException {
    final String queryValue = ClientUtils.escapeQueryChars(rdfAbout);
    try {
      this.solrClient.deleteByQuery(SolrV2Field.EUROPEANA_ID + ":" + queryValue);
    } catch (SolrServerException | IOException e) {
      throw new IndexerRelatedIndexingException("Removal of record failed: " + rdfAbout, e);
    }
  }

  @Override
  public void removeDataset(String datasetId, Date maxUpdatedDate)
      throws IndexerRelatedIndexingException {
    try {
      final StringBuilder solrQuery = new StringBuilder();
      final String datasetIdRegexEscaped =
          ClientUtils.escapeQueryChars(RecordUtils.getRecordIdPrefix(datasetId)) + "*";
      solrQuery.append(SolrV2Field.EUROPEANA_ID).append(':').append(datasetIdRegexEscaped);

      if (maxUpdatedDate != null) {
        //Set date format properly for Solr, the timezone has to be added
        DateFormat dateFormat = new SimpleDateFormat(CommonStringValues.DATE_FORMAT_Z, Locale.US);
        dateFormat.setTimeZone(TimeZone.getTimeZone("UTC"));
        solrQuery.append(" AND ").append(SolrV2Field.TIMESTAMP_UPDATED).append(":[* TO ")
            .append(dateFormat.format(maxUpdatedDate)).append('}');
      }
      this.solrClient.deleteByQuery(solrQuery.toString());
    } catch (SolrServerException | IOException e) {
      throw new IndexerRelatedIndexingException("Removal of record failed: " + datasetId, e);
    }
  }

  @Override
  public void triggerFlushOfPendingChanges(boolean blockUntilComplete)
      throws IndexerRelatedIndexingException {
    try {
      this.solrClient.commit(blockUntilComplete, blockUntilComplete);
    } catch (SolrServerException | IOException e) {
      throw new IndexerRelatedIndexingException("Error while flushing changes.", e);
    }
  }

  @Override
  public void close() throws IOException {
    if (this.solrClientToClose != null) {
      this.solrClientToClose.close();
    }
  }
}

