package eu.europeana.indexing.redirect.v2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mongodb.client.MongoClient;
import eu.europeana.indexing.IndexingSettings;
import eu.europeana.indexing.SettingsPersistenceAccess;
import eu.europeana.indexing.base.TestContainer;
import eu.europeana.indexing.base.TestContainerFactoryIT;
import eu.europeana.indexing.base.TestContainerType;
import eu.europeana.indexing.common.persistence.solr.v2.SolrV2Field;
import eu.europeana.indexing.exception.RedirectionNotSupportedIndexingException;
import eu.europeana.indexing.exception.SetupRelatedIndexingException;
import eu.europeana.indexing.redirect.v2.RedirectPersistenceV2Test.RedirectPersistenceV2LocalConfigTest;
import eu.europeana.indexing.utils.RdfWrapper;
import eu.europeana.metis.mongo.connection.MongoClientProvider;
import eu.europeana.metis.mongo.connection.MongoProperties;
import eu.europeana.metis.mongo.dao.RecordRedirectDao;
import eu.europeana.metis.mongo.model.RecordRedirect;
import eu.europeana.metis.schema.jibx.Aggregation;
import eu.europeana.metis.schema.jibx.Description;
import eu.europeana.metis.schema.jibx.EuropeanaType;
import eu.europeana.metis.schema.jibx.Identifier;
import eu.europeana.metis.schema.jibx.IsShownBy;
import eu.europeana.metis.schema.jibx.ProvidedCHOType;
import eu.europeana.metis.schema.jibx.ProxyType;
import eu.europeana.metis.schema.jibx.RDF;
import eu.europeana.metis.schema.jibx.ResourceOrLiteralType;
import eu.europeana.metis.schema.jibx.Title;
import eu.europeana.metis.solr.connection.SolrClientProvider;
import eu.europeana.metis.solr.connection.SolrProperties;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import org.apache.solr.client.solrj.SolrClient;
import org.apache.solr.client.solrj.SolrServerException;
import org.apache.solr.common.SolrInputDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;

@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = RedirectPersistenceV2LocalConfigTest.class)
class RedirectPersistenceV2Test {

  private static final String REDIRECT_DATABASE = "test_redirect";

  @Autowired
  RedirectPersistenceV2 redirectPersistence;

  @Autowired
  RecordRedirectDao redirectDao;

  @Autowired
  MongoClient mongoClient;

  @Autowired
  SolrClient solrClient;

  private static final DateTimeFormatter DATE_TIME_FORMATTER =
      DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

  public static long stringToEpochMillis(String dateString) {
    LocalDateTime localDateTime = LocalDateTime.parse(dateString + " 00:00:00", DATE_TIME_FORMATTER);
    Instant instant = localDateTime.toInstant(ZoneOffset.UTC);
    return instant.toEpochMilli();
  }

  /**
   * Dynamic properties.
   *
   * @param registry the registry
   */
  @DynamicPropertySource
  public static void dynamicProperties(DynamicPropertyRegistry registry) {
    TestContainer solrContainerIT = TestContainerFactoryIT.getContainer(TestContainerType.SOLR);
    solrContainerIT.dynamicProperties(registry);
    TestContainer mongoContainerIT = TestContainerFactoryIT.getContainer(TestContainerType.MONGO);
    mongoContainerIT.dynamicProperties(registry);
  }

  /**
   * Clean before each test.
   *
   * @throws Exception the exception
   */
  @BeforeEach
  void cleanBeforeTest() throws Exception {
    cleanSolrDocuments();
    mongoClient.getDatabase(REDIRECT_DATABASE).drop();
  }

  /**
   * Clean solr documents.
   *
   * @throws SolrServerException the solr server exception
   * @throws IOException the io exception
   */
  private void cleanSolrDocuments() throws SolrServerException, IOException {
    solrClient.deleteByQuery("*:*");
    solrClient.commit();
  }

  /**
   * The type Indexer impl local config test.
   */
  @Configuration
  static class RedirectPersistenceV2LocalConfigTest {

    /**
     * Mongo properties
     *
     * @param mongoHost the mongo host
     * @param mongoPort the mongo port
     * @return the mongo properties
     * @throws SetupRelatedIndexingException the setup related indexing exception
     */
    @Bean
    MongoProperties<SetupRelatedIndexingException> mongoProperties(@Value("${mongo.hosts}") String mongoHost,
        @Value("${mongo.port}") int mongoPort) throws SetupRelatedIndexingException {
      MongoProperties<SetupRelatedIndexingException> mongoProperties =
          new MongoProperties<>(SetupRelatedIndexingException::new);
      mongoProperties.setMongoHosts(new String[]{mongoHost}, new int[]{mongoPort});
      return mongoProperties;
    }

    /**
     * Mongo client
     *
     * @param mongoProperties the mongo properties
     * @return the mongo client
     * @throws Exception the exception
     */
    @Bean
    MongoClient mongoClient(MongoProperties<SetupRelatedIndexingException> mongoProperties) throws Exception {
      return new MongoClientProvider<>(mongoProperties).createMongoClient();
    }

    /**
     * Record redirect dao record redirect dao.
     *
     * @param mongoClient the mongo client
     * @return the record redirect dao
     */
    @Bean
    RecordRedirectDao redirectDao(MongoClient mongoClient) {
      return new RecordRedirectDao(mongoClient, REDIRECT_DATABASE);
    }

    /**
     * Indexing settings
     *
     * @param mongoHost the mongo host
     * @param mongoPort the mongo port
     * @param mongoDatabase the mongo database
     * @param mongoTombstoneDatabase the mongo tombstone database
     * @param mongoRedirectDatabase the mongo redirect database
     * @param solrHost the solr host
     * @return the indexing settings
     * @throws SetupRelatedIndexingException the setup related indexing exception
     * @throws URISyntaxException the uri syntax exception
     */
    @Bean
    IndexingSettings indexingSettings(@Value("${mongo.hosts}") String mongoHost,
        @Value("${mongo.port}") int mongoPort,
        @Value("${mongo.db}") String mongoDatabase,
        @Value("${mongo.tombstone.db}") String mongoTombstoneDatabase,
        @Value("${mongo.redirect.db}") String mongoRedirectDatabase,
        @Value("${metis.test.publish.solr.hosts}") String solrHost)
        throws SetupRelatedIndexingException, URISyntaxException {
      IndexingSettings indexingSettings = new IndexingSettings();
      indexingSettings.addMongoHost(new InetSocketAddress(mongoHost, mongoPort));
      indexingSettings.setMongoDatabaseName(mongoDatabase);
      indexingSettings.setMongoTombstoneDatabaseName(mongoTombstoneDatabase);
      indexingSettings.setRecordRedirectDatabaseName(mongoRedirectDatabase);
      indexingSettings.addSolrHost(new URI(solrHost));
      return indexingSettings;
    }

    /**
     * Sets connection provider.
     *
     * @param settings the settings
     * @return the connection provider
     * @throws SetupRelatedIndexingException the setup related indexing exception
     */
    @Bean
    SettingsPersistenceAccess settingsConnectionProvider(IndexingSettings settings)
        throws SetupRelatedIndexingException {
      return new SettingsPersistenceAccess(settings);
    }

    /**
     * Redirect persistence v 2 redirect persistence v 2.
     *
     * @param settingsPersistenceAccess the settings persistence access
     * @return the redirect persistence v 2
     * @throws RedirectionNotSupportedIndexingException the redirection not supported indexing exception
     */
    @Bean
    RedirectPersistenceV2 redirectPersistenceV2(SettingsPersistenceAccess settingsPersistenceAccess)
        throws RedirectionNotSupportedIndexingException {
      return (RedirectPersistenceV2) settingsPersistenceAccess.getRedirectPersistence();
    }


    /**
     * Solr properties solr properties.
     *
     * @param solrHost the solr host
     * @return the solr properties
     * @throws URISyntaxException the uri syntax exception
     * @throws SetupRelatedIndexingException the setup related indexing exception
     */
    @Bean
    SolrProperties<SetupRelatedIndexingException> solrProperties(
        @Value("${metis.test.publish.solr.hosts}") String solrHost)
        throws URISyntaxException, SetupRelatedIndexingException {
      SolrProperties<SetupRelatedIndexingException> solrProperties =
          new SolrProperties<>(SetupRelatedIndexingException::new);
      solrProperties.addSolrHost(new URI(solrHost));
      return solrProperties;
    }

    /**
     * Solr client solr client.
     *
     * @param properties the properties
     * @return the solr client
     * @throws Exception the exception
     */
    @Bean
    SolrClient solrClient(SolrProperties<SetupRelatedIndexingException> properties) throws Exception {
      return new SolrClientProvider<>(properties).createSolrClient().getSolrClient();
    }
  }

  @Test
  void skipSearchWhenAboutIsNull() throws Exception {
    // Given - When - Then
    assertNull(redirectPersistence.performRedirection(rdf(null, "identifier", null, null, null),
        new Date(), List.of()));
  }

  @Test
  void skipsSearchWhenRdfAndDatasetIdsHaveNoMatchingInformation() throws Exception {
    // Given - When - Then
    assertNull(redirectPersistence.performRedirection(rdf("/datasetAlpha/newItem", null, null, null, null),
        new Date(), List.of()));
  }

  @Test
  void skipsSearchWhenOnlyUnpairedFieldsArePresent() throws Exception {
    // Given - When - Then
    assertNull(redirectPersistence.performRedirection(rdf("/datasetAlpha/newItem", "identifier", null, null, null),
        new Date(), List.of()));
  }

  @Test
  void exactOlderDatasetIdMatchCreatesAndUpdatesMappings() throws Exception {
    // Given
    Date created = new Date(stringToEpochMillis("1970-01-01"));
    Date redirectDate = new Date(stringToEpochMillis("1970-05-01"));
    addSolrDocument("/datasetAlpha/item1", "datasetAlpha_name", created, null, null, null);
    // to be eliminated any redirects Y -> ?.
    redirectDao.createUpdate(new RecordRedirect("/datasetGamma/item1", "/datasetOmega/item1", new Date(stringToEpochMillis("1970-01-01"))));
    // to be eliminated any redirects X -> ? except X -> Y.
    redirectDao.createUpdate(new RecordRedirect("/datasetGamma/item1", "/datasetAlpha/item1", new Date(stringToEpochMillis("1970-01-01"))));
    // to be updated the new redirect X -> Y if one doesn't already exist.
    redirectDao.createUpdate(new RecordRedirect("/datasetAlpha/item1", "/sourceDataset/item1", new Date(stringToEpochMillis("1970-01-01"))));

    // When
    Date result = redirectPersistence.performRedirection(rdf("/datasetOmega/item1", null, null, null, null),
        redirectDate, List.of(" ", "datasetAlpha"));

    // Then
    assertEquals(created, result);
    // There is no redirects by the Y -> ?.
    assertTrue(redirectDao.getRecordRedirectsByOldId("/datasetOmega/item1").isEmpty());
    // There is no redirects by the X -> ? except X -> Y.
    assertTrue(redirectDao.getRecordRedirectsByOldId("/datasetAlpha/item1").stream()
        .anyMatch(recordRedirect -> "/datasetOmega/item1".equals(recordRedirect.getNewId())));
    // There is the new redirect X -> Y
    assertTrue(redirectDao.getRecordRedirectsByNewId("/datasetOmega/item1").stream()
        .anyMatch(recordRedirect -> "/sourceDataset/item1".equals(recordRedirect.getOldId())));
  }

  @Test
  void exactIdentifierMatchTakesPrecedenceOverHeuristicMatch() throws Exception {
    // Given
    // create record on solr exact id
    addSolrDocument("/datasetAlpha/item", "datasetAlpha_name", new Date(stringToEpochMillis("1970-01-01")), "identifier", "title", null);
    // create record on solr other id
    addSolrDocument("/datasetAlpha/heuristic", "datasetAlpha_name", new Date(stringToEpochMillis("1970-02-01")), "identifier", "title", null);

    // When
    Date result = redirectPersistence.performRedirection(
        rdf("/datasetOmega/item", "identifier", "title", null, null), new Date(), List.of("datasetAlpha"));

    // Then
    assertEquals(new Date(stringToEpochMillis("1970-01-01")), result);
  }

  @Test
  void matchesFirstHeuristicGroupUsingTitle() throws Exception {
    // Given
    Date created = new Date(stringToEpochMillis("1999-07-07"));
    // create record on solr
    addSolrDocument("/datasetAlpha/title", "datasetOmega_name", created, "identifier", "title", null);

    // When - Then
    assertEquals(created, redirectPersistence.performRedirection(
        rdf("/datasetOmega/title", "identifier", "title", null, null), new Date(), List.of()));
  }

  @Test
  void matchesFirstHeuristicGroupUsingLiteralAndResourceDescriptions() throws Exception {
    // Given descriptionOrShownBy
    Date literalDate = new Date(stringToEpochMillis("1999-07-07"));
    // create record on solr
    addSolrDocument("/datasetAlpha/literal", "datasetOmega_name", literalDate, "identifier", null, "literal description");
    // When - Then
    assertEquals(literalDate, redirectPersistence.performRedirection(
        rdf("/datasetOmega/literal", "identifier", null, null, "literal description"), new Date(), List.of()));

    cleanSolrDocuments();
    // Given descriptionOrShownBy
    Date resourceDate = new Date(stringToEpochMillis("1998-10-28"));
    addSolrDocument("/datasetAlpha/resource", "datasetOmega_name", resourceDate, "identifier", null,
        "http://example.org/resource-description", null);

    // When - Then
    assertEquals(resourceDate, redirectPersistence.performRedirection(
        rdf("/datasetOmega/resource", "identifier", null, null, "http://example.org/resource-description"),
        new Date(), List.of()));
  }

  @Test
  void matchesSecondHeuristicGroupUsingShownByAndTitleOrDescription() throws Exception {
    // Given
    Date titleDate = new Date(stringToEpochMillis("1999-07-07"));
    // create record on solr with title
    addSolrDocument("/datasetAlpha/shown-title", "datasetOmega_name", titleDate, null, "shown title",
        "http://example.org/image.jpg");

    // When - Then
    assertEquals(titleDate, redirectPersistence.performRedirection(
        rdf("/datasetOmega/shown-title", null, "shown title", "http://example.org/image.jpg", null),
        new Date(), List.of()));

    cleanSolrDocuments();
    // Given
    Date descriptionDate = new Date(stringToEpochMillis("1998-10-28"));
    // create record on solr with description and no title
    addSolrDocument("/datasetAlpha/shown-description", "datasetOmega_name", descriptionDate, null,
        null, "shown description", "http://example.org/image.jpg");

    // When - Then
    assertEquals(descriptionDate, redirectPersistence.performRedirection(
        rdf("/datasetOmega/shown-description", null, null, "http://example.org/image.jpg", "shown description"),
        new Date(), List.of()));
  }

  @Test
  void matchesThirdHeuristicGroupAndKeepsExistingMapping() throws Exception {
    // Given
    Date created = new Date(stringToEpochMillis("1999-07-07"));
    // create record on solr
    addSolrDocument("/datasetAlpha/third", "datasetOmega_name", created, "identifier", null,
        "http://example.org/image.jpg");
    redirectDao.createUpdate(new RecordRedirect("/datasetOmega/third", "/datasetAlpha/third", new Date(stringToEpochMillis("1970-07-01"))));

    // When
    assertEquals(created, redirectPersistence.performRedirection(
        rdf("/datasetOmega/third", "identifier", null, "http://example.org/image.jpg", null),
        new Date(), List.of()));

    // Then
    List<RecordRedirect> existing = redirectDao.getRecordRedirectsByOldId("/datasetAlpha/third");
    assertEquals(1, existing.size());
    assertEquals("/datasetOmega/third", existing.getFirst().getNewId());
  }

  @Test
  void returnsEarliestCreationDateForMultipleMatches() throws Exception {
    // Given
    // create record on solr
    addSolrDocument("/datasetAlpha/one", "datasetOmega_name", new Date(stringToEpochMillis("1970-05-01")), "identifier", "title", null);
    addSolrDocument("/datasetAlpha/two", "datasetOmega_name", new Date(stringToEpochMillis("1970-01-01")), "identifier", "title", null);

    // When
    Date result = redirectPersistence.performRedirection(
        rdf("/datasetOmega/multiple", "identifier", "title", null, null), new Date(), List.of());

    // Then
    assertEquals(new Date(stringToEpochMillis("1970-01-01")), result);
  }

  @Test
  void discardsSolrFalsePositiveWithoutCreatingRedirects() throws Exception {
    // Given
    // create record on solr with other dataset
    addSolrDocument("/datasetAlpha/false-positive", "other_dataset", new Date(stringToEpochMillis("1999-07-07")), "different", "different",
        null);
    // When - Then
    assertNull(redirectPersistence.performRedirection(
        rdf("/datasetOmega/false-positive", "identifier", "title", null, null), new Date(), List.of()));
    assertTrue(redirectDao.getRecordRedirectsByOldId("/datasetAlpha/false-positive").isEmpty());
  }

  @Test
  void emptySearchResultReturnsNull() throws Exception {
    // Given - When - Then
    assertNull(redirectPersistence.performRedirection(
        rdf("/datasetOmega/empty", null, null, null, null), new Date(), List.of("datasetAlpha")));
  }

  @Test
  void malformedAboutCanStillMatchOlderDatasetIdentifier() throws Exception {
    // Given
    // create record on solr malformed id
    addSolrDocument("/datasetAlpha/", "datasetAlpha_dataset", new Date(stringToEpochMillis("1999-07-07")), null, null, null);

    // When - Then
    assertEquals(new Date(stringToEpochMillis("1999-07-07")), redirectPersistence.performRedirection(
        rdf("malformed", null, null, null, null), new Date(), List.of("datasetAlpha")));
  }

  @Test
  void selfRedirectIsIgnored() throws Exception {
    // Given
    // create record on solr
    addSolrDocument("/datasetOmega/self", "datasetOmega_name", new Date(stringToEpochMillis("1999-07-07")), null, null, null);

    // When - Then
    assertNull(redirectPersistence.performRedirection(
        rdf("/datasetOmega/self", null, null, null, null), new Date(), List.of("datasetAlpha")));
    assertTrue(redirectDao.getRecordRedirectsByOldId("/datasetOmega/self").isEmpty());
  }

  /**
   * Add solr document helper 1
   *
   * @param id the id
   * @param datasetName the dataset name
   * @param created the created
   * @param identifier the identifier
   * @param title the title
   * @param descriptionOrShownBy the description or shown by
   * @throws Exception the exception
   */
  private void addSolrDocument(String id, String datasetName, Date created,
      String identifier, String title, String descriptionOrShownBy) throws Exception {
    if (descriptionOrShownBy != null
        && (descriptionOrShownBy.startsWith("http://") || descriptionOrShownBy.startsWith("https://"))) {
      addSolrDocument(id, datasetName, created, identifier, title, null, descriptionOrShownBy);
    } else {
      addSolrDocument(id, datasetName, created, identifier, title, descriptionOrShownBy, null);
    }
  }

  /**
   * Add solr document helper 2
   *
   * @param id the id
   * @param datasetName the dataset name
   * @param created the created
   * @param identifier the identifier
   * @param title the title
   * @param descriptionOrShownBy the description or shown by
   * @param shownBy the shown by
   * @throws Exception the exception
   */
  private void addSolrDocument(String id, String datasetName, Date created, String identifier,
      String title, String descriptionOrShownBy, String shownBy) throws Exception {
    SolrInputDocument document = new SolrInputDocument();
    document.setField(SolrV2Field.EUROPEANA_ID.toString(), id);
    document.setField(SolrV2Field.EDM_DATASETNAME.toString(), datasetName);
    document.setField(SolrV2Field.TIMESTAMP_CREATED.toString(), created);
    if (identifier != null) {
      document.setField(SolrV2Field.PROXY_DC_IDENTIFIER.toString(), identifier);
    }
    if (title != null) {
      document.setField(SolrV2Field.PROXY_DC_TITLE.toString(), title);
    }
    if (shownBy != null) {
      document.setField(SolrV2Field.PROVIDER_AGGREGATION_EDM_IS_SHOWN_BY.toString(), shownBy);
      if (descriptionOrShownBy != null) {
        document.setField(SolrV2Field.PROXY_DC_DESCRIPTION.toString(), descriptionOrShownBy);
      }
    } else if (descriptionOrShownBy != null) {
      document.setField(SolrV2Field.PROXY_DC_DESCRIPTION.toString(), descriptionOrShownBy);
    }
    solrClient.add(document);
    solrClient.commit();
  }

  /**
   * Rdf wrapper helper
   *
   * @param about the about
   * @param identifier the identifier
   * @param title the title
   * @param shownBy the shown by
   * @param description the description
   * @return the rdf wrapper
   */
  private static RdfWrapper rdf(String about, String identifier, String title, String shownBy,
      String description) {
    RDF rdf = new RDF();
    ProvidedCHOType cho = new ProvidedCHOType();
    cho.setAbout(about);
    rdf.setProvidedCHOList(List.of(cho));

    if (identifier != null || title != null || description != null) {
      ProxyType proxy = new ProxyType();
      List<EuropeanaType.Choice> choices = new ArrayList<>();
      if (identifier != null) {
        Identifier value = new Identifier();
        value.setString(identifier);
        EuropeanaType.Choice choice = new EuropeanaType.Choice();
        choice.setIdentifier(value);
        choices.add(choice);
      }
      if (title != null) {
        Title value = new Title();
        value.setString(title);
        EuropeanaType.Choice choice = new EuropeanaType.Choice();
        choice.setTitle(value);
        choices.add(choice);
      }
      if (description != null) {
        Description value = new Description();
        if (description.startsWith("http://") || description.startsWith("https://")) {
          ResourceOrLiteralType.Resource resource = new ResourceOrLiteralType.Resource();
          resource.setResource(description);
          value.setResource(resource);
        } else {
          value.setString(description);
        }
        EuropeanaType.Choice choice = new EuropeanaType.Choice();
        choice.setDescription(value);
        choices.add(choice);
      }
      proxy.setChoiceList(choices);
      rdf.setProxyList(List.of(proxy));
    }

    if (shownBy != null) {
      IsShownBy isShownBy = new IsShownBy();
      isShownBy.setResource(shownBy);
      Aggregation aggregation = new Aggregation();
      aggregation.setIsShownBy(isShownBy);
      rdf.setAggregationList(List.of(aggregation));
    }
    return new RdfWrapper(rdf);
  }
}
