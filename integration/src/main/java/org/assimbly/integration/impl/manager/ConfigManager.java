package org.assimbly.integration.impl.manager;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.time.Duration;
import java.util.*;

import net.sf.saxon.xpath.XPathFactoryImpl;
import org.apache.camel.*;
import org.apache.camel.catalog.CamelCatalog;
import org.apache.camel.catalog.DefaultCamelCatalog;
import org.apache.camel.component.http.HttpComponent;
import org.apache.camel.component.jms.JmsComponent;
import org.apache.camel.component.quartz.QuartzComponent;
import org.apache.camel.spi.*;
import org.apache.camel.util.concurrent.ThreadType;
import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.assimbly.dil.blocks.beans.*;
import org.assimbly.dil.blocks.processors.*;

import org.assimbly.dil.listener.TriggerMisfireWatchdog;
import org.assimbly.util.mail.AttachmentAttacher;
import org.eclipse.jetty.server.SecureRequestCustomizer;
import org.eclipse.jetty.util.thread.VirtualThreadPool;
import org.quartz.Scheduler;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;

import org.apache.camel.builder.ThreadPoolProfileBuilder;
import org.apache.camel.component.direct.DirectComponent;
import org.apache.camel.component.jetty12.JettyHttpComponent12;
import org.apache.camel.component.kamelet.KameletComponent;
import org.apache.camel.component.seda.SedaComponent;
import org.apache.camel.component.springrabbit.SpringRabbitMQComponent;
import org.apache.camel.jsonpath.JsonPathLanguage;
import org.apache.camel.language.xpath.XPathLanguage;
import org.apache.camel.support.ExpressionAdapter;
import org.apache.camel.support.PluginHelper;
import org.apache.camel.support.ResourceHelper;
import org.apache.camel.support.SimpleRegistry;
import org.apache.camel.util.concurrent.ThreadPoolRejectedPolicy;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;

import org.apache.hc.client5.http.ssl.NoopHostnameVerifier;
import org.assimbly.cookies.CookieStore;
import org.assimbly.dil.blocks.beans.enrich.EnrichStrategy;
import org.assimbly.dil.blocks.beans.json.JsonAggregateStrategy;
import org.assimbly.dil.blocks.beans.xml.XmlAggregateStrategy;
import org.assimbly.dil.blocks.errorhandler.TryCatchRouteConfiguration;
import org.assimbly.dil.event.EventConfigurer;
import org.assimbly.dil.event.domain.Collection;
import org.assimbly.dil.transpiler.marshalling.catalog.CustomKameletCatalog;
import org.assimbly.docconverter.DocConverter;
import org.assimbly.multipart.processor.MultipartProcessor;
import org.assimbly.xmltojson.CustomXmlJsonDataFormat;
import org.json.JSONArray;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.yaml.snakeyaml.Yaml;

import javax.xml.xpath.XPathFactory;

public class ConfigManager {

    protected static final Logger log = LoggerFactory.getLogger(ConfigManager.class);

    private static final ObjectMapper mapper = new ObjectMapper();

    private final CamelContext context;
    private final SimpleRegistry registry;

    ConcurrentMap<String, String> collectorsMap;

    private TriggerMisfireWatchdog triggerMisfireWatchdog;

    public ConfigManager(CamelContext context, SimpleRegistry registry) {
        this.context = context;
        this.registry = registry;

    }

    public void setTriggerMisfireWatchdog() {
        try {

            QuartzComponent quartzComponent = context.getComponent("quartz", QuartzComponent.class);
            Scheduler scheduler = quartzComponent.getScheduler();

            if (scheduler != null) {
                long misfireThresholdMs = Long.parseLong(System.getenv().getOrDefault("QUARTZ_MISFIRE_THRESHOLD", "60000"));
                long watchdogIntervalMs = Long.parseLong(System.getenv().getOrDefault("QUARTZ_MISFIRE_WATCHDOG_INTERVAL", "5000"));
                stopTriggerMisfireWatchdog();
                triggerMisfireWatchdog = new TriggerMisfireWatchdog(scheduler, misfireThresholdMs, watchdogIntervalMs);
                triggerMisfireWatchdog.start();
            }

        } catch (Exception e) {
            log.warn("setTriggerMisfireWatchdog failed",e);
        }
    }

    public void stopTriggerMisfireWatchdog() {
        if (triggerMisfireWatchdog != null) {
            triggerMisfireWatchdog.stop();
            triggerMisfireWatchdog = null;
        }
    }

    public void setDebugging(boolean debugging) {
        context.setDebugging(debugging);
    }

    public void setTracing(boolean tracing, String traceType) {

        if (traceType.equalsIgnoreCase("backlog")) {
            context.setBacklogTracing(true);
        } else if (traceType.equalsIgnoreCase("default")) {
            Tracer tracer = context.getTracer();
            tracer.setEnabled(tracing);
        }

    }

    public void setStreamCaching(boolean streamCaching) {
        long factor = 128;
        context.setStreamCaching(streamCaching);
        context.getStreamCachingStrategy().setSpoolThreshold(factor * 1024);
        context.getStreamCachingStrategy().setBufferSize(128 * 1024);
    }

    public void setSuppressLoggingOnTimeout(boolean suppressLoggingOnTimeout) {
        context.getShutdownStrategy().setSuppressLoggingOnTimeout(suppressLoggingOnTimeout);
        context.getShutdownStrategy().setTimeUnit(TimeUnit.MILLISECONDS);
    }

    public void setForceShutdownOnTimeout(boolean force) {
        context.getShutdownStrategy().setShutdownNowOnTimeout(force);
    }

    public void setCertificateStore(boolean certificateStore, SSLManager sslManager) throws Exception {
        if (certificateStore) {
            sslManager.setSSLContext(context, registry);
        }
    }

    public void setMetrics(boolean metrics, StatsManager statsManager) {
        if (metrics) {
            statsManager.setMetrics();
        }
    }

    public void setHistoryMetrics(boolean setHistoryMetrics, StatsManager statsManager) {
        if (setHistoryMetrics) {
            statsManager.setHistoryMetrics();
        }
    }

    public void setHealthChecks(boolean enable, StatsManager statsManager) {
        statsManager.setHealthChecks(enable);
    }

    public void setErrorRegistry(boolean enable){
        if(enable){
            ErrorRegistry errorRegistry = context.getErrorRegistry();
            errorRegistry.setEnabled(true);
            errorRegistry.setMaximumEntries(1000);
            errorRegistry.setTimeToLive(Duration.ofHours(24));
        }

    }

    public void setDefaultBlocks() throws Exception {

        //Add services
        context.addService(new CustomXmlJsonDataFormat());

        //rest configuratonion
        RestConfiguration rc = new RestConfiguration();
        rc.setComponent("jetty");
        rc.setEndpointProperties(Map.of("sslContextParameters", "#sslContext"));
        rc.setScheme("https");
        rc.setHost("0.0.0.0");
        rc.setPort(9001);
        context.setRestConfiguration(rc);

        //components
        DirectComponent directComponent = new DirectComponent();
        directComponent.setTimeout(300000);

        //Add components to a custom name
        context.addComponent("sync", directComponent);
        context.addComponent("async", new SedaComponent());

        //lets exceptions in sync steps reach a try-catch step instead of the dead letter channel
        context.addRoutes(new TryCatchRouteConfiguration());

        KameletComponent kameletComponent = new KameletComponent();
        kameletComponent.setLocation("classpath:kamelets");
        context.addComponent("function", kameletComponent);

        HttpComponent httpComponent = context.getComponent("https", HttpComponent.class);
        httpComponent.setHttpClientConfigurer(HttpClientBuilder::disableAutomaticRetries);

        JettyHttpComponent12 jettyHttpComponent12 = getJettyConfiguration();

        JsonPathLanguage jsonpath = (JsonPathLanguage) context.resolveLanguage("jsonpath");
        jsonpath.setWriteAsString(true);
        jsonpath.setUnpackArray(true);

        XPathLanguage xPathLanguage = (XPathLanguage) context.resolveLanguage("xpath");
        xPathLanguage.setSaxon(true);

        context.addComponent("jetty-nossl", jettyHttpComponent12);
        context.addComponent("jetty", jettyHttpComponent12);
        context.addComponent("rabbitmq", new SpringRabbitMQComponent());
        context.addComponent("activemq", new JmsComponent());

        QuartzComponent quartz = context.getComponent("quartz", QuartzComponent.class);
        quartz.setProperties(Map.of(
                "org.quartz.threadPool.threadCount", System.getenv().getOrDefault("QUARTZ_THREAD_COUNT", "10"),
                "org.quartz.jobStore.misfireThreshold", System.getenv().getOrDefault("QUARTZ_MISFIRE_THRESHOLD", "60000")
        ));

        // Add bean/processors and other custom classes to the registry
        registry.bind("AggregateStrategy", new AggregateStrategy());
        registry.bind("AS2KeyProcessor", new AS2KeyProcessor());
        registry.bind("AS2MDNProcessor", new AS2MDNProcessor());
        registry.bind("AttachmentAttacher",new AttachmentAttacher());
        registry.bind("counter", new AtomicInteger());
        registry.bind("CurrentAggregateStrategy", new AggregateStrategy());
        registry.bind("CurrentEnrichStrategy", new EnrichStrategy());
        registry.bind("CustomHttpHeaderFilterStrategy", new CustomHttpHeaderFilterStrategy());
        registry.bind("CustomHttpBinding", new CustomHttpBinding());
        registry.bind("detachSplitBodyProcessor", new DetachSplitBodyProcessor());
        registry.bind("exceptionAsJson", new ExceptionAsJsonProcessor());
        registry.bind("flowCookieStore", new CookieStore());
        registry.bind("FlowLogger", new FlowLogger());
        registry.bind("InputStreamToStringProcessor", new InputStreamToStringProcessor());
        registry.bind("JsonAggregateStrategy", new JsonAggregateStrategy());
        registry.bind("ManageFlowProcessor", new ManageFlowProcessor());
        registry.bind("multipartProcessor", new MultipartProcessor());
        registry.bind("permissiveHostnameVerifier", new NoopHostnameVerifier());
        registry.bind("RoutingRulesProcessor", new RoutingRulesProcessor());
        registry.bind("saxonXPathFactory", XPathFactory.class, new XPathFactoryImpl());
        registry.bind("SetOriginalMessageProcessor", new SetOriginalMessageProcessor());
        registry.bind("SetBodyProcessor", new SetBodyProcessor());
        registry.bind("SetHeadersProcessor", new SetHeadersProcessor());
        registry.bind("SetPatternProcessor", new SetPatternProcessor());
        registry.bind("SqlProcessor", new SqlProcessor());
        registry.bind("TryCatchResetProcessor", new TryCatchResetProcessor());
        registry.bind("UblSchemaValidationProcessor", new UblSchemaValidationProcessor());
        registry.bind("Unzip", new UnzipProcessor());
        registry.bind("uuid-function", new UuidExtensionFunction());
        registry.bind("XmlAggregateStrategy", new XmlAggregateStrategy());
    }

    private JettyHttpComponent12 getJettyConfiguration() {

        JettyHttpComponent12 jettyHttpComponent12 = new JettyHttpComponent12();

        //general settings
        jettyHttpComponent12.setRequestHeaderSize(80000);
        jettyHttpComponent12.setResponseHeaderSize(80000);
        jettyHttpComponent12.setUseXForwardedForHeader(true);
        jettyHttpComponent12.setSendServerVersion(false);

        //security settings
        SecureRequestCustomizer customizer = new SecureRequestCustomizer();
        customizer.setSniHostCheck(false);
        customizer.setSniRequired(false);
        jettyHttpComponent12.setSecureRequestCustomizer(customizer);

        //virtual threads settings
        VirtualThreadPool virtualThreadPool = new VirtualThreadPool();
        virtualThreadPool.setName("CamelJettyVirtual");
        jettyHttpComponent12.setThreadPool(virtualThreadPool);

        return jettyHttpComponent12;
    }

    public void setSimpleFunctions() {

        SimpleFunctionRegistry simpleFunctionRegistry = PluginHelper.getSimpleFunctionRegistry(context);
        Language simpleLanguage = context.resolveLanguage("simple");

        Expression flowVersion = simpleLanguage.createExpression("${variable:group:${routeGroup}:MetaData.FlowVersion}");
        simpleFunctionRegistry.addFunction("flowVersion", flowVersion);

        Expression flowId = simpleLanguage.createExpression("${variable:group:${routeGroup}:MetaData.FlowID}");
        simpleFunctionRegistry.addFunction("flowId", flowId);

        Expression flowName = simpleLanguage.createExpression("${variable:group:${routeGroup}:MetaData.FlowName}");
        simpleFunctionRegistry.addFunction("flowName", flowName);

        Expression tenant = simpleLanguage.createExpression("${variable:group:${routeGroup}:MetaData.TenantName}");
        simpleFunctionRegistry.addFunction("tenant", tenant);

        Expression environment = simpleLanguage.createExpression("${variable:group:${routeGroup}:MetaData.EnvironmentName}");
        simpleFunctionRegistry.addFunction("environment", environment);

    }

    /** Adds simple functions, like ${xmltojson}, that convert the message body from one format to another. */
    public void setDocConverterSimpleFunctions() {

        Map<String, UnaryOperator<String>> converters = Map.ofEntries(
                Map.entry("xmltojson", DocConverter::xmlToJson),
                Map.entry("xmltoyaml", DocConverter::xmlToYaml),
                Map.entry("xmltocsv", DocConverter::xmlToCsv),
                Map.entry("jsontoxml", DocConverter::jsonToXml),
                Map.entry("jsontoyaml", DocConverter::jsonToYaml),
                Map.entry("jsontocsv", DocConverter::jsonToCsv),
                Map.entry("yamltoxml", DocConverter::yamlToXml),
                Map.entry("yamltojson", DocConverter::yamlToJson),
                Map.entry("yamltocsv", DocConverter::yamlToCsv),
                Map.entry("csvtoxml", DocConverter::csvToXml),
                Map.entry("csvtojson", DocConverter::csvToJson),
                Map.entry("csvtoyaml", DocConverter::csvToYaml)
        );

        SimpleFunctionRegistry simpleFunctionRegistry = PluginHelper.getSimpleFunctionRegistry(context);

        converters.forEach((name, converter) -> simpleFunctionRegistry.addFunction(name, new ExpressionAdapter() {
            @Override
            public Object evaluate(Exchange exchange) {
                return converter.apply(exchange.getMessage().getBody(String.class));
            }
        }));

    }

    public void setDefaultThreadProfile(int poolSize, int maxPoolSize, int maxQueueSize) {

        ThreadPoolProfile threadPoolProfile = context.getExecutorServiceManager().getDefaultThreadPoolProfile();
        threadPoolProfile.setPoolSize(poolSize);
        threadPoolProfile.setMaxPoolSize(maxPoolSize);
        threadPoolProfile.setMaxQueueSize(queueSizeOrTaskLimit(maxPoolSize, maxQueueSize));

        log.info("Apache Camel Thread model:{}", ThreadType.current());

    }

    public void setThreadProfile(String name, int poolSize, int maxPoolSize, int maxQueueSize) {
        ThreadPoolProfileBuilder builder = new ThreadPoolProfileBuilder(name);
        builder.poolSize(poolSize).maxPoolSize(maxPoolSize).maxQueueSize(queueSizeOrTaskLimit(maxPoolSize, maxQueueSize)).rejectedPolicy(ThreadPoolRejectedPolicy.CallerRuns).keepAliveTime(10L);
        context.getExecutorServiceManager().registerThreadPoolProfile(builder.build());
    }

    // With virtual threads Camel ignores the pool sizes and runs as many tasks at the same time as the queue size.
    // The maximum pool size is passed there, so that it stays the limit on the tasks that run at the same time.
    private static int queueSizeOrTaskLimit(int maxPoolSize, int maxQueueSize) {
        return ThreadType.current() == ThreadType.VIRTUAL ? maxPoolSize : maxQueueSize;
    }

    public void setGlobalOptions() {

        //enable allow original message
        context.setAllowUseOriginalMessage(true);

        //enable breadcrumb for tracing
        context.setUseBreadcrumb(true);

        //enable to capture the size of message (body and headers)
        context.setMessageSize(true);

        //JMX settings
        ManagementAgent managementAgent = context.getManagementStrategy().getManagementAgent();
        managementAgent.setRegisterAlways(false);
        managementAgent.setRegisterNewRoutes(true);
        managementAgent.setOnlyRegisterProcessorWithCustomId(true);
        managementAgent.setEndpointRuntimeStatisticsEnabled(false);
        managementAgent.setLoadStatisticsEnabled(false);
        managementAgent.setStatisticsLevel(ManagementStatisticsLevel.RoutesOnly);
        managementAgent.setMBeansLevel(ManagementMBeansLevel.RoutesOnly);

        //enable timestamp in the eventNotifier (log, route and step collectors)
        context.getManagementStrategy().getEventFactory().setTimestampEnabled(true);

        String[] componentNames = {"ftp", "ftps", "sftp", "file", "sql", "scheduler", "timer", "quartz", "smtp", "pop3", "imap", "smtps", "pop3s", "imaps"};
        for (String componentName : componentNames) {
            Component component = context.getComponent(componentName);
            if (component != null) {
                PropertyConfigurer propertyConfigurer = component.getComponentPropertyConfigurer();
                if (propertyConfigurer != null) {
                    propertyConfigurer.configure(context, component, "bridgeErrorHandler", "true", true);
                }
            }
        }

    }

    public void setRouteTemplates() {

        List<String> resourceNames = getKamelets();

        //Set to use the list globally
        CustomKameletCatalog.addAllNames(resourceNames);

        RoutesLoader routesLoader = PluginHelper.getRoutesLoader(context);

        for (String resourceName : resourceNames) {

            Resource resource = ResourceHelper.resolveResource(context,"classpath:kamelets/" + resourceName);

            try {
                routesLoader.loadRoutes(resource);
            } catch (Exception e) {
                log.warn("Could not load Kamelet: {}. Reason: {}", resourceName, e.getMessage());
            }

        }

    }

    private List<String> getKamelets() {
        try (InputStream is = getClass().getResourceAsStream("/kamelets/index.txt")) {
            if (is == null) {
                log.warn("No kamelets are loaded: the index /kamelets/index.txt is not on the classpath");
                return Collections.emptyList();
            }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {

                return reader.lines().toList();
            }
        } catch (IOException | UncheckedIOException e) {
            log.warn("No kamelets are loaded: the index /kamelets/index.txt can't be read", e);
            return Collections.emptyList();
        }
    }

    public String getListOfStepTemplates() {

        List<String> kamelets = new ArrayList<>(getKamelets());

        for (int i = 0; i < kamelets.size(); i++) {
            String kamelet = kamelets.get(i);
            if (kamelet.endsWith(".kamelet.yaml")) {
                kamelets.set(i, kamelet.substring(9, kamelet.length() - 13));
            }
        }

        kamelets.sort(Comparator.naturalOrder());

        JSONArray jsonArray = new JSONArray(kamelets);

        return jsonArray.toString();

    }

    /** A name of a classpath resource (such as a step template) without a path in it. */
    public static boolean isResourceName(String name) {
        return name != null && !name.isBlank() && !name.contains("/") && !name.contains("\\") && !name.contains("..");
    }

    /** Reads a classpath resource as text; fails when the resource does not exist. */
    public static String readResource(String resourceName) throws IOException {
        ClassLoader contextLoader = Thread.currentThread().getContextClassLoader();
        ClassLoader loader = contextLoader != null ? contextLoader : ConfigManager.class.getClassLoader();
        try (InputStream is = loader.getResourceAsStream(resourceName)) {
            if (is == null) {
                throw new IllegalArgumentException("resource " + resourceName + " not found.");
            }
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    public String getStepTemplate(String mediaType, String stepName) throws Exception {

        if (!isResourceName(stepName)) {
            throw new IllegalArgumentException("Invalid step template name: " + stepName);
        }

        String resourceName = "kamelets/" + stepName + ".kamelet.yaml";
        String resourceAsString = readResource(resourceName);

        if (mediaType.contains("xml")) {
            resourceAsString = DocConverter.yamlToXml(resourceAsString);
        } else if (mediaType.contains("json")) {
            resourceAsString = DocConverter.yamlToJson(resourceAsString);
        }

        return resourceAsString;

    }

    public JSONArray addCollectorsConfiguration(String mediaType, String configuration) throws Exception {

        JSONArray collectorIds = new JSONArray();

        if (mediaType.contains("xml")) {
            configuration = DocConverter.xmlToJson(configuration);
        } else if (mediaType.contains("yaml")) {
            configuration = DocConverter.yamlToJson(configuration);
        }

        Collection[] collections = mapper.readValue(configuration, Collection[].class);

        for (Collection collection : collections) {

            EventConfigurer eventConfigurer = new EventConfigurer(collection.getId(), context);

            String configured = eventConfigurer.add(collection);

            if (!configured.equalsIgnoreCase("configured")) {
                break;
            }else{
                collectorIds.put(collection.getId());
            }
            
        }

        return collectorIds;

    }

    public JSONArray removeCollectorsConfiguration(String mediaType, String configuration) throws Exception {

        JSONArray collectorIds = new JSONArray();

        if (mediaType.contains("xml")) {
            configuration = DocConverter.xmlToJson(configuration);
        } else if (mediaType.contains("yaml")) {
            configuration = DocConverter.yamlToJson(configuration);
        }

        Collection[] collections = mapper.readValue(configuration, Collection[].class);

        for (Collection collection : collections) {

            String removed = removeCollectorConfiguration(collection.getId());

            if (!removed.equalsIgnoreCase("removed")) {
                break;
            }else{
                collectorIds.put(collection.getId());
            }

        }

        return collectorIds;

    }




    public String addCollectorConfiguration(String collectorId, String mediaType, String configuration) {

        if (mediaType.contains("xml")) {
            configuration = DocConverter.xmlToJson(configuration);
        } else if (mediaType.contains("yaml")) {
            configuration = DocConverter.yamlToJson(configuration);
        }

        EventConfigurer eventConfigurer = new EventConfigurer(collectorId, context);

        return eventConfigurer.add(configuration);

    }

    public String removeCollectorConfiguration(String collectorId) {
        EventConfigurer eventConfigurer = new EventConfigurer(collectorId, context);
        return eventConfigurer.remove(collectorId);
    }

    public String convertDefaultYAMLToConfiguration(String fileName, String configuration) {

        StringBuilder xmlRoute = new StringBuilder();
        Yaml yaml = new Yaml();

        if (configuration.startsWith("- from:") || configuration.contains("kind: Integration") || configuration.contains("kind: Kamelet")) {
            if (configuration.startsWith("- from:")) {
                configuration = Strings.CS.replace(configuration, "\n", "\n  ");
            }

            configuration = StringUtils.substringAfter(configuration, "from:");

            configuration = "- route:\n" +
                    "    id: " + fileName + "-1\n" +
                    "    from:" + configuration;
        }

        String[] routes = StringUtils.splitByWholeSeparator(configuration, "- route:\n");

        for (String route : routes) {

            route = "- route:\n" + route;

            List<Map<String, Object>> yamlRoutes = yaml.load(route);

            int index = 0;
            for (Map<String, Object> yamlRoute : yamlRoutes) {

                Map<String, String> routeMap = getRouteMap(yamlRoute);

                String id = routeMap.get("id");
                if (id == null || id.isEmpty()) {
                    id = fileName + "-" + index++;
                }

                //put yaml route into xml route
                xmlRoute.append("<route id=\"").append(id).append("\"><yamldsl><![CDATA[").append(route).append("]]></yamldsl></route>");

            }

        }

        return "<routes id=\"" + fileName + "\" xmlns=\"http://camel.apache.org/schema/spring\">" + xmlRoute + "</routes>";

    }

    private static Map<String, String> getRouteMap(Map<String, Object> yamlRoute) {
        Map<String, String> routeMap = new ConcurrentHashMap<>();
        Object value = yamlRoute.get("route");

        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entry.getKey() instanceof String keyStr && entry.getValue() instanceof String valueStr) {
                    routeMap.put(keyStr, valueStr);
                }
            }
        }

        return routeMap;
    }

    public String getCatalogSummary(String mediaType) {

        CamelCatalog catalog = new DefaultCamelCatalog();
        String result = catalog.summaryAsJson();

        if (mediaType.contains("xml")) {
            result = DocConverter.jsonToXml(result);
        } else if (mediaType.contains("yaml")) {
            result = DocConverter.jsonToYaml(result);
        }

        return result;
    }

    public String getCatalogList(String mediaType, String list) {

        CamelCatalog catalog = new DefaultCamelCatalog();

        String result = switch (list) {
            case "components" -> catalog.listComponentsAsJson();
            case "dataformats" -> catalog.listDataFormatsAsJson();
            case "languages" -> catalog.listLanguagesAsJson();
            case "models" -> catalog.listModelsAsJson();
            case "beans" -> catalog.listBeansAsJson();
            case "transformers" -> catalog.listTransformersAsJson();
            case "others" -> catalog.listOthersAsJson();
            default -> "{}";
        };


        if (mediaType.contains("xml")) {
            result = DocConverter.jsonToXml(result);
        } else if (mediaType.contains("yaml")) {
            result = DocConverter.jsonToYaml(result);
        }

        return result;
    }

    public String getCatalogSchema(String mediaType, String schema, String name) {

        CamelCatalog catalog = new DefaultCamelCatalog();

        String result = switch (schema) {
            case "component" -> catalog.componentJSonSchema(name);
            case "language" -> catalog.languageJSonSchema(name);
            case "dataformat" -> catalog.dataFormatJSonSchema(name);
            case "main" -> catalog.mainJsonSchema();
            case "model" -> catalog.modelJSonSchema(name);
            case "transformer" -> catalog.transformerJSonSchema(name);
            case "other" -> catalog.otherJSonSchema(name);
            default -> "{}";
        };

        if (mediaType.contains("xml")) {
            result = DocConverter.jsonToXml(result);
        } else if (mediaType.contains("yaml")) {
            result = DocConverter.jsonToYaml(result);
        }

        return result;
    }

}