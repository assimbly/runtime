package org.assimbly.integration.impl;

import org.apache.camel.*;
import org.apache.camel.spi.*;
import org.assimbly.dil.validation.*;
import java.util.*;
import java.util.regex.Pattern;

import org.assimbly.integration.impl.manager.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import org.apache.camel.catalog.DefaultCamelCatalog;
import org.apache.camel.catalog.EndpointValidationResult;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.impl.engine.ExplicitCamelContextNameStrategy;

import org.apache.camel.model.Model;
import org.apache.camel.model.RouteDefinition;
import org.apache.camel.support.DefaultExchange;
import org.apache.camel.support.PluginHelper;
import org.apache.camel.support.SimpleRegistry;
import org.apache.camel.xml.LwModelToXMLDumper;
import org.apache.commons.lang3.StringUtils;

import org.assimbly.dil.loader.FlowLoaderReport;
import org.assimbly.dil.validation.beans.FtpSettings;
import org.assimbly.dil.validation.beans.JdbcConnectionSettings;
import org.assimbly.dil.validation.beans.Regex;
import org.assimbly.dil.validation.beans.ValidationExpression;
import org.assimbly.dil.validation.beans.script.EvaluationRequest;
import org.assimbly.dil.validation.beans.script.EvaluationResponse;
import org.assimbly.docconverter.DocConverter;
import org.assimbly.util.EncryptionUtil;
import org.assimbly.util.error.ValidationErrorMessage;
import org.assimbly.util.helper.JsonHelper;
import org.jasypt.properties.EncryptableProperties;
import org.json.JSONArray;
import org.json.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.yaml.snakeyaml.Yaml;


import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.stream.IntStream;


public class CamelIntegration extends BaseIntegration {

    protected static final Logger log = LoggerFactory.getLogger(CamelIntegration.class);

    private static final ObjectMapper mapper = new ObjectMapper();

    private final CamelContext context;
    private final SimpleRegistry registry = new SimpleRegistry();
    private final FlowManager flowManager;
    private final SSLManager sslManager;
    private final StatsManager statsManager;
    private final ConfigManager configManager;
    private final StartupManager startupManager = new StartupManager();
    private final InstalledFlowsManager installedFlowsManager = new InstalledFlowsManager();
    private volatile boolean started;
    private volatile boolean flowsRestorePending;
    private RouteController routeController;
    private Properties encryptionProperties;
    // empty until setCaching() loads the store
    private ConcurrentMap<String, TreeMap<String, String>> flowsMap = new ConcurrentHashMap<>();
    private ConcurrentMap<String, String> collectorsMap = new ConcurrentHashMap<>();
    // one lock per flow: install, start, stop, pause, ... of the same flow never run at the same time
    private final ConcurrentMap<String, Object> flowLocks = new ConcurrentHashMap<>();

    public CamelIntegration(boolean useDefaultSettings) throws Exception {
        super();
        System.setProperty("camel.threads.virtual.enabled", "true");
        context = new DefaultCamelContext(registry);
        this.sslManager = new SSLManager();
        this.flowManager = new FlowManager(context, installedFlowsManager);
        this.statsManager = new StatsManager(context, flowManager);
        this.configManager = new ConfigManager(context, registry);
        init(useDefaultSettings);
    }

    private void init(boolean useDefaultSettings) throws Exception {

        //set the name of the runtime
        context.setNameStrategy(new ExplicitCamelContextNameStrategy("assimbly"));
        context.setManagementName("assimbly");

        //setting tracing standby to true, so it can be enabled during runtime
        context.setTracingStandby(true);

        //set management tasks
        routeController = context.getRouteController();

        //load settings into a separate thread
        if (useDefaultSettings) {
            setDefaultSettings();
        }

    }

    public void setDefaultSettings() throws Exception {

        configManager.setRouteTemplates();

        configManager.setGlobalOptions();

        configManager.setDefaultBlocks();

        configManager.setSimpleFunctions();

        configManager.setDocConverterSimpleFunctions();

        configManager.setDefaultThreadProfile(10, 50, 5000);

        configManager.setThreadProfile("wiretapProfile", 0, 20, 2500);

        configManager.setCertificateStore(true, sslManager);

        configManager.setDebugging(false);

        configManager.setSuppressLoggingOnTimeout(true);

        configManager.setForceShutdownOnTimeout(true);

        configManager.setStreamCaching(true);

        configManager.setMetrics(true, statsManager);

        configManager.setHistoryMetrics(true, statsManager);

        configManager.setHealthChecks(true, statsManager);

        configManager.setErrorRegistry(true);

    }

    public synchronized void start() {

        // start Camel context
        if (!started) {

            context.start();
            started = true;

            // Restore the cached flows after a restart
            if (flowsRestorePending) {
                flowsRestorePending = false;
                restoreCachedFlows();
            }

            // Keep index-paused flows stopped after context start
            flowManager.enforceDesiredPausedFlows();

            configManager.setTriggerMisfireWatchdog();

            log.info("Integration Runtime started");
        }

    }

    public synchronized void stop() throws Exception {
        if (dilStore != null) {
            super.getFlowConfigurations().clear();
        }
        configManager.stopTriggerMisfireWatchdog();
        if (context != null) {
            for (Route route : context.getRoutes()) {
                routeController.stopRoute(route.getId());
                context.removeRoute(route.getId());
            }

            context.stop();
            started = false;
            log.info("Integration stopped");

        }
    }

    public boolean isStarted() {
        return started;
    }

    public String installFlow(String flowId, long timeout, String mediaType, String configuration) {
        synchronized (flowLock(flowId)) {
            return installFlowLocked(flowId, timeout, mediaType, configuration);
        }
    }

    private String installFlowLocked(String flowId, long timeout, String mediaType, String configuration) {

        try {
            super.setFlowConfiguration(flowId, mediaType, configuration);
        } catch (Exception e) {
            log.error("Flow configuration failed for flowId: {} and mediaType: {}", flowId, mediaType, e);
            flowManager.markFailed(flowId);
            FlowLoaderReport report = new FlowLoaderReport(flowId, flowId, "0");
            return flowManager.finishReport(report, flowId, "error", e.getMessage(), "error", "failed").getReport();
        }

        FlowLoaderReport report = flowManager.startFlow(flowId, super.getFlowConfiguration(flowId), timeout);

        if (report == null || StringUtils.isEmpty(report.getReport())) {
            log.warn("Flow failed to start. Removing configuration for flowId: {}", flowId);
            super.removeFlowConfiguration(flowId);
            flowManager.markFailed(flowId);
            return null;
        }

        if(report.isStatusFailed()) {
            log.warn("Flow failed to start. Removing configuration for flowId: {}", flowId);
            super.removeFlowConfiguration(flowId);
            flowManager.markFailed(flowId);
        } else {
            flowManager.clearFailed(flowId);
            registerInstalledFlow(flowId, super.getFlowConfiguration(flowId), InstalledFlowsManager.FlowEntry.STATUS_STARTED);
        }

        return report.getReport();
    }

    public String uninstallFlow(String flowId, long timeout) {
        synchronized (flowLock(flowId)) {
            super.removeFlowConfiguration(flowId);
            installedFlowsManager.unregister(flowId);
            flowManager.clearFailed(flowId);
            return flowManager.stopFlow(flowId, timeout);
        }
    }

    public String testFlow(String flowId, long timeout, String mediaType, String configuration) {
        synchronized (flowLock(flowId)) {
            // a test doesn't change what is installed: the stored configuration of the flow is put back afterwards
            TreeMap<String, String> installedConfiguration = super.getFlowConfiguration(flowId);
            try {
                return testFlowLocked(flowId, timeout, mediaType, configuration);
            } finally {
                restoreFlowConfiguration(flowId, installedConfiguration);
            }
        }
    }

    private String testFlowLocked(String flowId, long timeout, String mediaType, String configuration) {

        try {
            super.setFlowConfiguration(flowId, mediaType, configuration);

            String flowReport = flowManager.startFlow(flowId, super.getFlowConfiguration(flowId), timeout).getReport();
            String testReport = flowManager.testFlow(flowId);
            flowManager.stopFlow(flowId, timeout);

            return mergeJson(flowReport, testReport);

        } catch (Exception e) {
            log.error("Flow configuration failed for flowId: {} and mediaType: {}", flowId, mediaType, e);
            FlowLoaderReport report = new FlowLoaderReport(flowId, flowId, "0");
            return flowManager.finishReport(report, flowId, "error", e.getMessage(), "error", "failed").getReport();
        }

    }

    public void setCaching() {

        log.info("Init DIL Store (Storing collectors and flows)");
        initDilStore();

        collectorsMap = dilStore.getCollectorsMap();
        flowsMap = dilStore.getFlowsMap();

        if (!collectorsMap.isEmpty() || !flowsMap.isEmpty()) {
            startupManager.waitForDependencies();
        }

        if(!collectorsMap.isEmpty()) {
            log.info("Found {} cached collectors. Restoring collectors...", collectorsMap.size());
            try {
                addAllCollectors();
                log.info("Restored collectors from cache.");
            } catch (Exception e) {
                log.error("Failed to restore collectors from cache.",e);
            }
        }

        if(!flowsMap.isEmpty()) {
            if (started) {
                restoreCachedFlows();
            } else {
                log.info("Found {} cached flows. Restoring them when the integration starts.", flowsMap.size());
                flowManager.markToRestore(flowsMap.keySet());
                flowsRestorePending = true;
            }
        }

    }

    /** Restores the cached flows one by one; one that fails is logged and left out, and the others go on. */
    private void restoreCachedFlows() {
        log.info("Restoring {} cached flows...", flowsMap.size());
        List<String> flowIds = List.copyOf(flowsMap.keySet());
        flowManager.markToRestore(flowIds);
        List<String> failed = new ArrayList<>();
        for (String flowId : flowIds) {
            synchronized (flowLock(flowId)) {
                try {
                    TreeMap<String, String> flowProps = flowsMap.get(flowId);
                    // uninstalled meanwhile
                    if (flowProps != null && !flowManager.restoreFlow(flowId, flowProps)) {
                        failed.add(flowId);
                    }
                } finally {
                    flowManager.restoreDone(flowId);
                }
            }
        }
        if (failed.isEmpty()) {
            log.info("Restored flows from cache.");
        } else {
            log.error("Restored flows from cache; {} failed and are left out: {}", failed.size(), failed);
        }
    }

    public CamelContext getContext() {
        return context;
    }

    public ProducerTemplate getProducerTemplate() {
        return context.createProducerTemplate();
    }

    public ConsumerTemplate getConsumerTemplate() {
        return context.createConsumerTemplate();
    }

    public void send(Object messageBody, ProducerTemplate template) {
        template.sendBody(messageBody);
    }

    public void sendWithHeaders(Object messageBody, TreeMap<String, Object> messageHeaders, ProducerTemplate template) {
        template.sendBodyAndHeaders(messageBody, messageHeaders);
    }


    public void send(String uri, Object messageBody, Integer numberOfTimes) throws IOException {

        try (ProducerTemplate template = context.createProducerTemplate()) {

            if (numberOfTimes.equals(1)) {
                log.info("Sending {} message to {}", numberOfTimes, uri);
                template.sendBody(uri, messageBody);
            } else {
                log.info("Sending {} messages to {}", numberOfTimes, uri);
                IntStream.range(0, numberOfTimes).forEach(_ -> template.sendBody(uri, messageBody));
            }
        }
    }

    public void sendWithHeaders(String uri, Object messageBody, TreeMap<String, Object> messageHeaders, Integer numberOfTimes) throws IOException {

        try (ProducerTemplate template = context.createProducerTemplate()) {

            Exchange exchange = new DefaultExchange(context);
            exchange.getIn().setBody(messageBody);
            exchange = setHeaders(exchange, messageHeaders);

            if (numberOfTimes.equals(1)) {
                log.info("Sending {} message to {}", numberOfTimes, uri);
                template.send(uri, exchange);
            } else {
                log.info("Sending {} messages to {}", numberOfTimes, uri);
                // every send gets its own copy, as a route changes the exchange it processes
                Exchange original = exchange;
                IntStream.range(0, numberOfTimes).forEach(_ -> template.send(uri, original.copy()));
            }
        }

    }

    public String sendRequest(String uri, Object messageBody) throws IOException {

        try (ProducerTemplate template = context.createProducerTemplate()) {

            log.info("Sending request message to {}", uri);

            return template.requestBody(uri, messageBody, String.class);
        }
    }

    public String sendRequestWithHeaders(String uri, Object messageBody, TreeMap<String, Object> messageHeaders) {

        try (ProducerTemplate template = context.createProducerTemplate()) {
            Exchange exchange = new DefaultExchange(context);
            exchange.getIn().setBody(messageBody);
            exchange = setHeaders(exchange, messageHeaders);
            exchange.setPattern(ExchangePattern.InOut);

            log.info("Sending request message to {}", uri);
            Exchange result = template.send(uri, exchange);

            return result.getMessage().getBody(String.class);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }

    }

    public Exchange setHeaders(Exchange exchange, TreeMap<String, Object> messageHeaders) {
        for (Map.Entry<String, Object> messageHeader : messageHeaders.entrySet()) {

            // A header value is language(expression), such as simple(${body}) or constant(text). Without it, it is a constant.
            String key = messageHeader.getKey();
            String header = String.valueOf(messageHeader.getValue());
            String value = StringUtils.substringBetween(header, "(", ")");
            String language = StringUtils.substringBefore(header, "(");

            if (value == null) {
                exchange.getIn().setHeader(key, header);
            } else if (language.equals("constant")) {
                exchange.getIn().setHeader(key, value);
            } else {
                Language resolvedLanguage = exchange.getContext().resolveLanguage(language);
                Expression expression = resolvedLanguage.createExpression(value);
                exchange.getIn().setHeader(key, expression.evaluate(exchange, String.class));
            }

        }

        return exchange;
    }

    private Object flowLock(String flowId) {
        return flowLocks.computeIfAbsent(flowId, _ -> new Object());
    }

    private String notInstalledReport(String flowId, String event) {
        FlowLoaderReport report = new FlowLoaderReport(flowId, flowId, "0");
        return flowManager.finishReport(report, flowId, event, "Flow is not installed", "error", "failed").getReport();
    }

    private void restoreFlowConfiguration(String flowId, TreeMap<String, String> previous) {
        if (dilStore == null) {
            return;
        }
        if (previous != null) {
            super.setFlowConfiguration(flowId, previous);
        } else {
            super.removeFlowConfiguration(flowId);
        }
    }

    @Override
    public void setEncryptionProperties(Properties encryptionProperties) {
        this.encryptionProperties = encryptionProperties;
        EncryptionUtil encryptionUtil = getEncryptionUtil();

        EncryptableProperties encryptableProperties = new EncryptableProperties(encryptionUtil.getTextEncryptor());

        registry.bind("encryptableProperties", encryptableProperties);
        flowManager.setFallbackEncryptionUtil(encryptionUtil);
        // Connections decrypt their keys with the key the rest of the Flow is decrypted with, so a connection's
        // password encrypted with ASSIMBLY_ENCRYPTION_SECRET decrypts like a step option's
        registry.bind("encryptionUtil", EncryptionUtil.class, flowManager.getEncryptionUtil());

        try {
            setCaching();
        } catch (Exception e) {
            log.error("Failed to load cached flows after setting encryption", e);
        }

    }

    public EncryptionUtil getEncryptionUtil() {
        return new EncryptionUtil(encryptionProperties.getProperty("password"), encryptionProperties.getProperty("algorithm"));
    }

    public void addAllCollectors() {
        // Snapshot first to release the read lock before any writes happen
        Map<String, String> snapshot = new HashMap<>(collectorsMap);

        snapshot.forEach((collectorsId,configuration) -> {
            try {
                if(configuration.startsWith("[")) {
                    addCollectorsConfiguration("application/json", configuration);
                }else{
                    addCollectorConfiguration(collectorsId, "application/json", configuration);
                }
                log.info("Started collectors: {}", collectorsId);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
    }

    @Override
    public String addCollectorsConfiguration(String mediaType, String configuration) throws Exception {

        JSONArray collectorIds = configManager.addCollectorsConfiguration(mediaType, configuration);

        for (int i = 0; i < collectorIds.length(); i++) {
            String collectorId = collectorIds.getString(i);
            dilStore.putCollector(collectorId, configuration);
        }

        return collectorIds.toString();

    }

    @Override
    public String removeCollectorsConfiguration(String mediaType, String configuration) throws Exception {

        JSONArray collectorIds = configManager.removeCollectorsConfiguration(mediaType, configuration);

        for (int i = 0; i < collectorIds.length(); i++) {
            String collectorId = collectorIds.getString(i);
            dilStore.removeCollector(collectorId);
        }

        return collectorIds.toString();

    }

    @Override
    public String addCollectorConfiguration(String collectorId, String mediaType, String configuration) throws Exception {
        dilStore.putCollector(collectorId,configuration);
        return configManager.addCollectorConfiguration(collectorId, mediaType, configuration);
    }



    @Override
    public String removeCollectorConfiguration(String collectorId) {
        dilStore.removeCollector(collectorId);
        return configManager.removeCollectorConfiguration(collectorId);
    }

    @Override
    public String getStepTemplate(String mediaType, String stepName) throws Exception {
        return configManager.getStepTemplate(mediaType, stepName);
    }

    @Override
    public String getCatalogSummary(String mediaType) {
        return configManager.getCatalogSummary(mediaType);
    }

    @Override
    public String getCatalogList(String mediaType, String list) {
        return configManager.getCatalogList(mediaType, list);
    }

    @Override
    public String getCatalogSchema(String mediaType, String schema, String name) {
        return configManager.getCatalogSchema(mediaType, schema, name);
    }





    @Override
    public String getListOfStepTemplates() {
        return configManager.getListOfStepTemplates();
    }

    public String getCamelRouteConfiguration(String id, String mediaType) throws Exception {

        StringBuilder buf = new StringBuilder();
        // dumped from the route model, so it also works without JMX management
        Model model = context.getCamelContextExtension().getContextPlugin(Model.class);
        // the light-weight dumper, as the JAXB dumper loses every step of a route from a route template (a Kamelet)
        // when it resolves placeholders. Each route is dumped on its own, so that it gets its own template parameters.
        ModelToXMLDumper dumper = new LwModelToXMLDumper();

        for (Route route : context.getRoutes()) {
            if (route.getId().equals(id) || route.getId().startsWith(id + "-")) {
                RouteDefinition definition = model.getRouteDefinition(route.getId());
                if (definition == null) {
                    continue;
                }
                String xmlConfiguration = dumper.dumpModelAsXml(context, definition, true, false, false)
                        .replaceFirst(" xmlns=\"http://camel.apache.org/schema/xml-io\"", "")
                        .trim();
                buf.append(xmlConfiguration.indent(4));
            }
        }

        String camelRouteConfiguration = buf.toString();

        if (camelRouteConfiguration.isEmpty()) {
            camelRouteConfiguration = "0";
        } else {
            camelRouteConfiguration = "<routes xmlns=\"http://camel.apache.org/schema/spring\">\n" +
                    camelRouteConfiguration +
                    "</routes>";
            if (mediaType.contains("json")) {
                camelRouteConfiguration = DocConverter.xmlToJson(camelRouteConfiguration);
            }
        }

        return camelRouteConfiguration;
    }

    public String getListOfSoapActions(String url, String mediaType) {

        String result;

        Class<?> clazz;
        try {
            clazz = Class.forName("org.assimbly.soap.SoapActionsService");
            Object soapActions = clazz.getDeclaredConstructor().newInstance();
            Method method = clazz.getDeclaredMethod("getSoapActions", String.class);
            result = (String) method.invoke(soapActions, url);
        } catch (Exception e) {
            log.error("SOAP Actions couldn't be retrieved.", e);
            result = "[]";
        }

        return result;

    }

    public String getDocumentation(String componentType, String mediaType) {

        DefaultCamelCatalog catalog = new DefaultCamelCatalog();

        String doc = catalog.componentJSonSchema(componentType);

        if (doc == null || doc.isEmpty()) {
            doc = "Unknown component";
        }

        return doc;
    }

    public String getDocumentationVersion() {

        DefaultCamelCatalog catalog = new DefaultCamelCatalog();

        return catalog.getCatalogVersion();
    }

    public String getComponents(boolean includeCustomComponents, String mediaType) throws Exception {

        DefaultCamelCatalog catalog = new DefaultCamelCatalog();

        String components = catalog.listComponentsAsJson();

        if (includeCustomComponents) {
            String customComponent = ConfigManager.readResource("custom-steps.json");
            components = JsonHelper.mergeJsonArray(components, customComponent, "name");
        }

        if (mediaType.contains("xml")) {
            components = DocConverter.jsonToXml(components);
        }

        return components;
    }

    @Override
    public String getComponentSchema(String componentType, String type, String mediaType) throws Exception {

        DefaultCamelCatalog catalog = new DefaultCamelCatalog();
        String schema = null;

        boolean catalogComponent = catalog.findComponentNames().contains(componentType);

        // A producer-only catalog component (such as http) has no consumer options, so its Source kamelet describes them
        boolean kameletSource = catalogComponent && "source".equalsIgnoreCase(type) && catalog.componentModel(componentType).isProducerOnly();

        if (!catalogComponent || kameletSource) {
            schema = getKameletSchema(componentType, type);
        }

        if (schema == null && catalogComponent) {
            schema = catalog.componentJSonSchema(componentType);
        }

        if (schema == null || schema.isEmpty()) {
            schema = "Unknown component";
        } else if (mediaType.contains("xml")) {
            schema = DocConverter.jsonToXml(schema);
        }

        return schema;
    }

    private String getKameletSchema(String componentType, String type) {
        if (!ConfigManager.isResourceName(componentType) || !ConfigManager.isResourceName(type)) {
            return null;
        }

        // a Sink runs the Action kamelet (with sink=true), like the transpiler does, so it has the same options
        String kameletType = "sink".equalsIgnoreCase(type) ? "action" : type;

        try {
            String kamelet = ConfigManager.readResource("kamelets/" + componentType + "-" + kameletType + ".kamelet.yaml");
            return retrieveKameletOptions(kamelet, componentType);
        } catch (Exception e) {
            log.debug("Kamelet schema not found for {}-{}: {}", componentType, type, e.getMessage());
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private String retrieveKameletOptions(String kameletYaml, String componentType) {
        // Set by the transpiler, not by the user: the connectionFactory comes from the Step's Connection
        Set<String> skipProperties = Set.of(
                "path", "in", "out", "sink", "routeId", "stepId", "routeConfigurationId", "flowId", "connectionFactory"
        );
        // A queue's transport is the JMS component it goes over; only a Call Flow's transport (sync or async) is a choice
        boolean skipTransport = componentType.equals("queue") || componentType.equals("queue-async");

        Yaml yaml = new Yaml();
        Map<String, Object> root = yaml.load(kameletYaml);
        Map<String, Object> spec = (Map<String, Object>) root.get("spec");
        Map<String, Object> definition = (Map<String, Object>) spec.get("definition");
        Map<String, Object> properties = (Map<String, Object>) definition.getOrDefault("properties", Map.of());
        if (properties == null) {
            properties = Map.of();
        }
        List<String> requiredList = (List<String>) definition.get("required");
        Set<String> required = requiredList != null ? new HashSet<>(requiredList) : Set.of();

        JSONObject schemaProperties = new JSONObject();
        for (Map.Entry<String, Object> entry : properties.entrySet()) {
            String name = entry.getKey();
            if (skipProperties.contains(name) || (skipTransport && name.equals("transport"))) {
                continue;
            }

            Map<String, Object> prop = (Map<String, Object>) entry.getValue();
            String propType = String.valueOf(prop.getOrDefault("type", "string"));

            JSONObject propertySchema = new JSONObject();
            propertySchema.put("kind", "parameter");
            propertySchema.put("displayName", prop.getOrDefault("title", name));
            propertySchema.put("group", "common");
            propertySchema.put("label", "");
            propertySchema.put("required", required.contains(name));
            propertySchema.put("type", propType);
            propertySchema.put("javaType", toJavaType(propType));
            propertySchema.put("deprecated", false);
            propertySchema.put("deprecationNote", "");
            propertySchema.put("autowired", false);
            propertySchema.put("secret", false);
            propertySchema.put("description", prop.getOrDefault("description", ""));
            if (prop.containsKey("default")) {
                propertySchema.put("defaultValue", prop.get("default"));
            }

            schemaProperties.put(name, propertySchema);
        }

        JSONObject component = new JSONObject();
        component.put("kind", "kamelet");
        component.put("name", componentType);

        JSONObject schema = new JSONObject();
        schema.put("component", component);
        schema.put("properties", schemaProperties);

        return schema.toString();
    }

    private String toJavaType(String type) {
        return switch (type) {
            case "boolean" -> "java.lang.Boolean";
            case "integer", "int" -> "java.lang.Integer";
            case "number" -> "java.lang.Double";
            default -> "java.lang.String";
        };
    }

    @Override
    public String getComponentParameters(String componentType, String mediaType) {

        DefaultCamelCatalog catalog = new DefaultCamelCatalog();

        String parameters = catalog.componentJSonSchema(componentType);

        if (parameters == null || parameters.isEmpty()) {
            parameters = "Unknown component";
        } else if (mediaType.contains("xml")) {
            parameters = DocConverter.jsonToXml(parameters);
        }

        return parameters;
    }

    @Override
    public boolean hasFlow(String flowId) {
        return flowManager.hasFlow(flowId);
    }

    @Override
    public boolean isFlowStarted(String flowId) {
        return flowManager.isFlowStarted(flowId);
    }

    @Override
    public String getFlowInfo(String flowId, String mediaType) {
        return flowManager.getFlowInfo(flowId, mediaType, flowsMap);
    }

    @Override
    public String getFlowStatus(String flowId) {
        return flowManager.getFlowStatus(flowId);
    }

    @Override
    public String getFlowUptime(String flowId) {
        return flowManager.getFlowUptime(flowId);
    }

    @Override
    public String getFlowLastError(String flowId) {
        return flowManager.getFlowLastError(flowId);
    }

    @Override
    public String getListOfFlows(String filter, String mediaType) {
        return flowManager.getListOfFlows(filter, mediaType);
    }

    @Override
    public String getListOfFlowsDetails(String filter, String mediaType) {
        return flowManager.getListOfFlowsDetails(filter, mediaType, flowsMap);
    }

    @Override
    public String getErrors(int maxNumberOfEntries, String mediaType) {
        return flowManager.getErrors(maxNumberOfEntries, mediaType);
    }

    @Override
    public String getFlowErrors(String flowId, int maxNumberOfEntries, String mediaType) {
        return flowManager.getFlowErrors(flowId, maxNumberOfEntries, mediaType);
    }

    @Override
    public String getStepErrors(String flowId, String stepId, int maxNumberOfEntries, String mediaType) {
        return flowManager.getStepErrors(flowId, stepId, maxNumberOfEntries, mediaType);
    }

    @Override
    public String getErrorByUid(String flowId, String stepId, long uid, String mediaType) {
        return flowManager.getErrorByUid(flowId, stepId, uid, mediaType);
    }

    @Override
    public void setConnection(TreeMap<String, String> props, String stepType) throws Exception {
        flowManager.setConnection(props, stepType);
    }

    @Override
    public String info(String mediaType) throws Exception {
        return statsManager.info(mediaType);
    }

    @Override
    public String getFlowExchanges(String flowId, boolean includeSteps, String mediaType) {
        return statsManager.getFlowExchanges(flowId, includeSteps, mediaType);
    }

    @Override
    public String getFlowTransactions(String flowId, String mediaType) {
        return statsManager.getFlowTransactions(flowId, mediaType);
    }

    @Override
    public String getFlowTotalExchanges(String flowId) {
        return statsManager.getFlowTotalExchanges(flowId);
    }

    @Override
    public String getFlowCompletedExchanges(String flowId) {
        return statsManager.getFlowCompletedExchanges(flowId);
    }

    @Override
    public String getFlowFailedExchanges(String flowId) {
        return statsManager.getFlowFailedExchanges(flowId);
    }

    @Override
    public String getFlowPendingExchanges(String flowId) {
        return statsManager.getFlowPendingExchanges(flowId);
    }

    @Override
    public String getFlowTotalTransactions(String flowId) {
        return statsManager.getFlowTotalTransactions(flowId);
    }

    @Override
    public String getFlowCompletedTransactions(String flowId) {
        return statsManager.getFlowCompletedTransactions(flowId);
    }

    @Override
    public String getFlowFailedTransactions(String flowId) {
        return statsManager.getFlowFailedTransactions(flowId);
    }

    @Override
    public String getFlowPendingTransactions(String flowId) {
        return statsManager.getFlowPendingTransactions(flowId);
    }

    @Override
    public String getStepExchanges(String flowId, String stepId, String mediaType) {
        return statsManager.getStepExchanges(flowId, stepId, mediaType);
    }

    @Override
    public String getFlowAlertsLog(String flowId) throws Exception {
        return flowManager.getFlowAlertsLog(flowId, 3);
    }

    @Override
    public long getFlowAlertsCount(String flowId) {
        return flowManager.getFlowAlertsCount(flowId);
    }

    @Override
    public TreeMap<String, String> getIntegrationAlertsCount() {
        return flowManager.getIntegrationAlertsCount(flowsMap);
    }

    @Override
    public String getFlowEventsLog(String flowId, Integer numberOfEntries) throws Exception {
        return flowManager.getFlowEventsLog(flowId, numberOfEntries);
    }

    @Override
    public String getFlowStats(String flowId, boolean fullStats, boolean includeMetaData, boolean includeSteps, String filter) {
        return statsManager.getFlowStats(flowId, fullStats, includeMetaData, includeSteps, flowsMap);
    }

    @Override
    public String getFlowStepStats(String flowId, String stepId, boolean fullStats) {
        return statsManager.getFlowStepStats(flowId, stepId, fullStats);
    }

    @Override
    public void resetStats() {
        statsManager.resetStats();
    }

    @Override
    public void resetFlowStats(String flowId) {
        statsManager.resetFlowStats(flowId);
    }

    @Override
    public String getHealth(String type, String mediaType) {
        return statsManager.getHealth(type, mediaType);
    }

    @Override
    public String getHealthByFlowIds(String flowIds, String type, String mediaType) {
        return statsManager.getHealthByFlowIds(flowIds, type, mediaType);
    }

    @Override
    public String getFlowHealth(String flowId, String type, boolean includeError, boolean includeSteps, boolean includeDetails, String mediaType) {
        return statsManager.getFlowHealth(flowId, type, includeError, includeSteps, includeDetails, mediaType);
    }

    @Override
    public String getFlowStepHealth(String flowId, String stepId, String type, boolean includeError, boolean includeDetails, String mediaType) {
        return statsManager.getFlowStepHealth(flowId, stepId, type, includeError, includeDetails, mediaType);
    }

    @Override
    public String getThreads(String mediaType, String filter, int topEntries) {
        return statsManager.getThreads(mediaType, filter, topEntries);
    }

    @Override
    public int countFlows(String filter, String mediaType) {
        return statsManager.countFlows(filter);
    }

    @Override
    public String countSteps(String filter, String mediaType) {
        return statsManager.countSteps(filter);
    }

    @Override
    public Certificate[] getCertificates(String url) {
        return sslManager.getCertificates(url);
    }

    @Override
    public Certificate getCertificateFromKeystore(String keystoreName, String keystorePassword, String certificateName) {
        return sslManager.getCertificateFromKeystore(keystoreName, keystorePassword, certificateName);
    }

    @Override
    public String importCertificateInKeystore(String keystoreName, String keystorePassword, String certificateName, Certificate certificate) {
        return sslManager.importCertificateInKeystore(keystoreName, keystorePassword, certificateName, certificate);
    }

    @Override
    public Map<String, Certificate> downloadCertificatesInKeystore(String keystoreName, String keystorePassword, Certificate[] certificates) throws Exception {
        return sslManager.downloadCertificatesInKeystore(keystoreName, keystorePassword, certificates);
    }

    @Override
    public Map<String, Certificate> importP12CertificateInKeystore(String keystoreName, String keystorePassword, String p12Certificate, String p12Password) throws Exception {
        return sslManager.importP12CertificateInKeystore(keystoreName, keystorePassword, p12Certificate, p12Password);
    }

    @Override
    public void deleteCertificateInKeystore(String keystoreName, String keystorePassword, String certificateName) throws Exception {
        sslManager.deleteCertificateInKeystore(keystoreName, keystorePassword, certificateName);
    }

    @Override
    public boolean removeFlow(String flowId) throws Exception {
        return flowManager.removeFlow(flowId);
    }

    @Override
    public void startAllFlows() {
        restoreCachedFlows();
    }

    @Override
    public String restartAllFlows() {
        return flowManager.restartAllFlows(flowsMap);
    }

    @Override
    public String pauseAllFlows() {
        flowsMap.forEach((flowId, _) -> pauseFlow(flowId));
        return FlowManager.FlowStatus.STARTED.toString();
    }

    @Override
    public String resumeAllFlows() {
        flowsMap.forEach((flowId, _) -> resumeFlow(flowId));
        return FlowManager.FlowStatus.RESUMED.toString();
    }

    @Override
    public String stopAllFlows() {
        return flowManager.stopAllFlows(flowsMap);
    }

    @Override
    public String startFlow(String flowId, long timeout) {
        synchronized (flowLock(flowId)) {
            TreeMap<String, String> flowProperties = super.getFlowConfiguration(flowId);
            if (flowProperties == null) {
                return notInstalledReport(flowId, "start");
            }

            FlowLoaderReport report = flowManager.startFlow(flowId, flowProperties, timeout);
            recordStart(flowId, flowProperties, report);
            return report.getReport();
        }
    }

    @Override
    public String restartFlow(String flowId, long timeout) {
        synchronized (flowLock(flowId)) {
            TreeMap<String, String> flowProperties = super.getFlowConfiguration(flowId);
            if (flowProperties == null) {
                return notInstalledReport(flowId, "restart");
            }

            FlowLoaderReport report = flowManager.restartFlow(flowId, flowProperties, timeout);
            recordStart(flowId, flowProperties, report);
            return report.getReport();
        }
    }

    @Override
    public String stopFlow(String flowId, long timeout) {
        synchronized (flowLock(flowId)) {
            // stopping a failed flow resets it: it has nothing running, so there is nothing else to stop
            if (flowManager.clearFailed(flowId) && !flowManager.hasFlow(flowId)) {
                FlowLoaderReport report = new FlowLoaderReport(flowId, flowId, "0");
                return flowManager.finishReport(report, flowId, "stop", "Stopped flow successfully", "info", "success").getReport();
            }
            return flowManager.stopFlow(flowId, timeout);
        }
    }

    /** A start or restart that fails leaves the flow failed; one that succeeds makes it installed and started. */
    private void recordStart(String flowId, TreeMap<String, String> flowProperties, FlowLoaderReport report) {
        if (report.isStatusSuccess()) {
            flowManager.clearFailed(flowId);
            registerInstalledFlow(flowId, flowProperties, InstalledFlowsManager.FlowEntry.STATUS_STARTED);
        } else {
            flowManager.markFailed(flowId);
        }
    }

    @Override
    public String resumeFlow(String flowId) {
        synchronized (flowLock(flowId)) {
            TreeMap<String, String> flowProperties = super.getFlowConfiguration(flowId);
            if (flowProperties == null) {
                return notInstalledReport(flowId, "resume");
            }

            FlowLoaderReport flowLoaderReport = flowManager.resumeFlow(flowId, flowProperties);
            if (flowLoaderReport.isStatusSuccess()) {
                flowManager.clearFailed(flowId);
                registerInstalledFlow(flowId, flowProperties, InstalledFlowsManager.FlowEntry.STATUS_STARTED);
            }
            return flowLoaderReport.getReport();
        }
    }

    @Override
    public String pauseFlow(String flowId) {
        synchronized (flowLock(flowId)) {
            FlowLoaderReport flowLoaderReport = flowManager.pauseFlow(flowId);
            if (flowLoaderReport.isStatusSuccess()) {
                registerInstalledFlow(flowId, super.getFlowConfiguration(flowId), InstalledFlowsManager.FlowEntry.STATUS_PAUSED);
            }
            return flowLoaderReport.getReport();
        }
    }

    @Override
    public String installRoute(String routeId, String route) {
        return flowManager.installRoute(routeId, route);
    }

    @Override
    public String getStats(String mediaType) {
        return statsManager.getStats(mediaType);
    }

    @Override
    public String getStepsStats(String mediaType) throws Exception {
        return statsManager.getStepsStats(mediaType);
    }

    @Override
    public String getFlowsStats(boolean fullStats, String mediaType) {
        return statsManager.getFlowsStats(fullStats, mediaType, flowsMap);
    }

    @Override
    public String getStatsByFlowIds(String flowIds, String filter, String mediaType) {
        return statsManager.getStatsByFlowIds(flowIds);
    }

    @Override
    public String getMetrics(String mediaType) {
        return statsManager.getMetrics(mediaType);
    }

    @Override
    public String getHistoryMetrics(String mediaType) {
        return statsManager.getHistoryMetrics(mediaType);
    }

    public String validateFlow(String uri) {

        DefaultCamelCatalog catalog = new DefaultCamelCatalog();
        EndpointValidationResult valid = catalog.validateEndpointProperties(uri);

        if (valid.hasErrors()) {
            return "invalid: " + valid.summaryErrorMessage(false);
        } else {
            return "valid";
        }

    }

    @Override
    public ValidationErrorMessage validateCron(String cronExpression) {
        CronValidator cronValidator = new CronValidator();
        return cronValidator.validate(cronExpression);
    }

    @Override
    public HttpsCertificateValidator.ValidationResult validateCertificate(String httpsUrl) {
        return HttpsCertificateValidator.validate(httpsUrl);
    }

    @Override
    public ValidationErrorMessage validateUrl(String url) {
        // Why: decrypted values go into the url as they are, without url-encoding, as when a flow's step is loaded.
        // So the url tested is the url the flow calls: a secret with & # ? or a space changes both the same way.
        String resolvedUrl;
        try {
            resolvedUrl = decryptEmbeddedValues(url, "httpUrl", flowManager.getEncryptionUtil());
        } catch (IllegalStateException e) {
            return new ValidationErrorMessage(e.getMessage());
        }
        UrlValidator urlValidator = new UrlValidator();
        return urlValidator.validate(resolvedUrl);
    }

    @Override
    public List<ValidationExpression> validateExpressions(List<org.assimbly.dil.validation.beans.ValidationExpression> expressions, boolean isPredicate) {
        ExpressionsValidator expressionValidator = new ExpressionsValidator();
        return expressionValidator.validate(expressions, isPredicate);
    }

    @Override
    public ValidationErrorMessage validateFtp(FtpSettings ftpSettings) throws IOException {
        if (ftpSettings == null) {
            return new ValidationErrorMessage("No FTP connection to test.");
        }
        FtpSettings resolved;
        try {
            resolved = copyWithDecryptedSecrets(ftpSettings, flowManager.getEncryptionUtil());
        } catch (IllegalStateException e) {
            return new ValidationErrorMessage(e.getMessage());
        }
        FtpValidator ftpValidator = new FtpValidator();
        return ftpValidator.validate(resolved);
    }

    @Override
    public ValidationErrorMessage validateJdbcConnection(JdbcConnectionSettings settings) {
        if (settings == null) {
            return new JdbcConnectionValidator().validate(null);
        }
        JdbcConnectionSettings resolved;
        try {
            resolved = copyWithDecryptedSecrets(settings, flowManager.getEncryptionUtil());
        } catch (IllegalStateException e) {
            return new ValidationErrorMessage(e.getMessage());
        }
        return new JdbcConnectionValidator().validate(resolved);
    }

    /** Copies every field of FtpSettings, so a field added there must be copied here too (the tests check this). */
    static FtpSettings copyWithDecryptedSecrets(FtpSettings source, EncryptionUtil encryptionUtil) {
        FtpSettings copy = new FtpSettings();
        copy.setUser(source.getUser());
        copy.setHost(source.getHost());
        copy.setPort(source.getPort());
        copy.setProtocol(source.getProtocol());
        copy.setImplicit(source.getImplicit());
        copy.setPkf(source.getPkf());
        copy.setPwd(decryptField(source.getPwd(), "pwd", encryptionUtil));
        copy.setPkfd(decryptField(source.getPkfd(), "pkfd", encryptionUtil));
        return copy;
    }

    /** Copies every field of JdbcConnectionSettings, so a field added there must be copied here too (the tests check this). */
    static JdbcConnectionSettings copyWithDecryptedSecrets(JdbcConnectionSettings source, EncryptionUtil encryptionUtil) {
        JdbcConnectionSettings copy = new JdbcConnectionSettings();
        copy.setDbtype(source.getDbtype());
        copy.setDbname(source.getDbname());
        copy.setHost(source.getHost());
        copy.setPort(source.getPort());
        copy.setUsername(source.getUsername());
        copy.setPassword(decryptField(source.getPassword(), "password", encryptionUtil));
        copy.setAuthentication(source.getAuthentication());
        copy.setPrincipal(source.getPrincipal());
        copy.setKeytab(decryptField(source.getKeytab(), "keytab", encryptionUtil));
        copy.setKdcHost(source.getKdcHost());
        copy.setSpnHost(source.getSpnHost());
        return copy;
    }

    static String decryptField(String value, String fieldName, EncryptionUtil encryptionUtil) {
        if (value == null || !value.startsWith(EncryptionUtil.ENCODE_PREFIX) || !value.endsWith(EncryptionUtil.ENCODE_SUFFIX)) {
            return value;
        }
        return decryptToken(value, fieldName, encryptionUtil);
    }

    static String decryptEmbeddedValues(String value, String fieldName, EncryptionUtil encryptionUtil) {
        return EncryptionUtil.replaceEncryptedValues(value, encrypted -> decryptToken(encrypted, fieldName, encryptionUtil));
    }

    private static String decryptToken(String encrypted, String fieldName, EncryptionUtil encryptionUtil) {
        if (encryptionUtil == null) {
            throw new IllegalStateException("Could not decrypt '" + fieldName + "': no encryption key is set.");
        }
        try {
            return encryptionUtil.decrypt(encrypted);
        } catch (IllegalArgumentException | IllegalStateException e) {
            // Why: the cause tells a wrong key ("Decryption failed") from a malformed value ("Invalid encrypted text format"). Never log the value.
            log.warn("Could not decrypt '{}' for validation", fieldName, e);
            throw new IllegalStateException("Could not decrypt '" + fieldName + "'.", e);
        }
    }

    @Override
    public AbstractMap.SimpleEntry<Integer, String> validateRegex(Regex regex) {
        RegexValidator regexValidator = new RegexValidator();
        return regexValidator.validate(regex);
    }

    @Override
    public EvaluationResponse validateScript(EvaluationRequest scriptRequest) {
        ScriptValidator scriptValidator = new ScriptValidator();
        return scriptValidator.validate(scriptRequest);
    }

    @Override
    public List<ValidationErrorMessage> validateXslt(String url, String xsltBody) {
        XsltValidator xsltValidator = new XsltValidator();
        return xsltValidator.validate(url, xsltBody);
    }

    @Override
    public String getCachedInstalledFlows(String name, String scheme, String tenant) {
        List<Map<String, String>> result = new ArrayList<>();

        for (Map.Entry<String, TreeMap<String, String>> entry : flowsMap.entrySet()) {
            String flowId = entry.getKey();
            TreeMap<String, String> config = entry.getValue();

            if (!matchesTenant(config, tenant)) {
                continue;
            }

            if ((name == null && scheme == null) || matchesNameAndScheme(config, name, scheme)) {
                result.add(buildFlowInfoMap(flowId, config));
            }
        }

        return toJson(result);
    }

    private boolean matchesTenant(Map<String, String> config, String tenant) {
        if (tenant == null) {
            return true;
        }
        String flowTenant = config.get(FlowManager.PROPERTY_FLOW_TENANT);
        return tenant.equalsIgnoreCase(flowTenant);
    }

    private boolean matchesNameAndScheme(Map<String, String> config, String name, String scheme) {
        for (Map.Entry<String, String> entry : config.entrySet()) {
            if (matchesSourceUri(entry.getKey(), entry.getValue(), name, scheme)) {
                return true;
            }
        }
        return false;
    }

    private boolean matchesSourceUri(String key, String value, String name, String scheme) {
        if (!key.startsWith("source.") || !key.endsWith(".uri")) {
            return false;
        }

        try {
            URI uri = new URI(value);

            if (scheme != null && !scheme.equalsIgnoreCase(uri.getScheme())) {
                return false;
            }

            String path = uri.getPath();
            String endpoint = path.substring(path.lastIndexOf("/") + 1).toLowerCase();

            return name == null || endpoint.equals(name.toLowerCase());
        } catch (Exception _) {
            return false;
        }
    }

    private String toJson(List<Map<String, String>> result) {
        return mapper.writeValueAsString(result);
    }
    @Override
    public String getInstalledFlowsIndex() {
        try {
            List<Map<String, String>> result = new ArrayList<>();
            installedFlowsManager.getAll().forEach((flowId, flowEntry) -> {
                Map<String, String> entry = new LinkedHashMap<>();
                entry.put("flowId", flowId);
                entry.put("version", flowEntry.getVersion());
                entry.put("tenant", flowEntry.getTenant());
                entry.put("status", flowEntry.getStatus());
                result.add(entry);
            });
            return mapper.writeValueAsString(result);
        } catch (Exception e) {
            log.error("Failed to serialize installed flows index", e);
            return "[]";
        }
    }

    private void registerInstalledFlow(String flowId, TreeMap<String, String> flowProperties, String status) {
        String version = "0";
        String tenant = "0";
        if (flowProperties != null) {
            version = flowProperties.getOrDefault(FlowManager.PROPERTY_FLOW_VERSION, "0");
            tenant = flowProperties.getOrDefault(FlowManager.PROPERTY_FLOW_TENANT, "0");
        }
        installedFlowsManager.register(flowId, version, tenant, status);
    }

    private static Map<String, String> buildFlowInfoMap(String flowId, TreeMap<String, String> config) {
        Map<String, String> flow = new HashMap<>();
        flow.put("id", flowId);
        flow.put("name", config.getOrDefault(FlowManager.PROPERTY_FLOW_NAME, flowId));
        return flow;
    }

    @Override
    public void deleteCacheEntry(String flowId) {
        super.removeFlowConfiguration(flowId);
    }

    @Override
    public void clearAllCache() {
        super.removeAllFlowConfiguration();
    }

    private String mergeJson(String flowJson, String testJson) {

        // Parse both strings into JsonNode trees
        JsonNode flowNode = mapper.readTree(flowJson);
        JsonNode testNode = mapper.readTree(testJson);

        // Create a new container and merge the fields
        ObjectNode merged = mapper.createObjectNode();
        merged.setAll((ObjectNode) flowNode);
        merged.setAll((ObjectNode) testNode);

        return mapper.writeValueAsString(merged);

    }

}