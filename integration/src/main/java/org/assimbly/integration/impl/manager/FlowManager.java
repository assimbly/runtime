package org.assimbly.integration.impl.manager;

import org.apache.camel.*;

import java.time.ZoneId;
import java.util.*;

import org.apache.camel.api.management.ManagedCamelContext;
import org.apache.camel.api.management.mbean.ManagedRouteGroupMBean;
import org.apache.camel.api.management.mbean.ManagedRouteMBean;
import org.apache.camel.api.management.mbean.RouteError;
import org.apache.camel.component.mail.MailAuthenticator;
import org.apache.camel.model.ModelCamelContext;
import org.apache.camel.model.RouteDefinition;
import org.apache.camel.spi.*;
import org.apache.camel.support.SimpleRegistry;
import org.apache.commons.io.FileUtils;
import org.apache.commons.lang3.StringUtils;
import org.assimbly.dil.blocks.beans.OAuth2MailAuthenticator;
import org.assimbly.dil.blocks.connections.Connection;
import org.assimbly.dil.blocks.processors.AS2KeyProcessor;
import org.assimbly.dil.loader.FlowLoader;
import org.assimbly.dil.loader.FlowLoaderReport;
import org.assimbly.dil.loader.RouteLoader;
import org.assimbly.dil.transpiler.XMLFileConfiguration;
import org.assimbly.docconverter.DocConverter;
import org.assimbly.docconverter.StringConverter;
import org.assimbly.util.BaseDirectory;
import org.assimbly.util.EncryptionUtil;
import org.assimbly.util.IntegrationUtil;
import org.assimbly.util.Settings;
import org.json.JSONArray;
import org.json.JSONObject;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathFactory;
import java.io.File;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.lang.reflect.InvocationTargetException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.cert.Certificate;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

public class FlowManager {

    protected static final Logger log = LoggerFactory.getLogger(FlowManager.class);

    // read per instance, not when the class loads, so it is Spring's value even if the class loaded before Spring started
    private final String encryptionSecret = Settings.get(Settings.ENCRYPTION_SECRET);

    // Decrypts the ENC(...) values in a Flow: with ASSIMBLY_ENCRYPTION_SECRET when it is set, otherwise with the key
    // the embedding application passes through setFallbackEncryptionUtil (null until then).
    private final AtomicReference<EncryptionUtil> encryptionUtil =
            new AtomicReference<>(hasEncryptionSecret() ? new EncryptionUtil(encryptionSecret) : null);

    private final CamelContext context;
    private final ManagedCamelContext managedContext;
    private final InstalledFlowsManager installedFlowsManager;
    // cached flows waiting to be restored after a restart; they show as "restarting"
    private final Set<String> flowsToRestore = ConcurrentHashMap.newKeySet();
    // flows that aren't running because their install, start or restore failed; they show as "failed"
    private final Set<String> failedFlows = ConcurrentHashMap.newKeySet();
    private final String baseDir = BaseDirectory.getInstance().getBaseDirectory();

    private static final long STOP_TIMEOUT = 300;

    private static final DateTimeFormatter LOG_FILE_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");

    private static final JsonMapper mapper = JsonMapper.builder().build();

    private static final Set<String> AS2_SECURITY_PARAMS = Set.of(
            "signingPrivateKey",
            "decryptingPrivateKey",
            "signingCertificateChain",
            "validateSigningCertificateChain"
    );

    private static final Set<String> AS2_SENSITIVE_PARAMS = Set.of("password", "alias");

    public static final String PROPERTY_FLOW_ENVIRONMENT = "flow.environment";
    public static final String PROPERTY_FLOW_NAME = "flow.name";
    public static final String PROPERTY_FLOW_TENANT = "flow.tenant";
    public static final String PROPERTY_FLOW_VERSION = "flow.version";
    public static final String PROPERTY_ID = "id";

    public FlowManager(CamelContext context) {
        this(context, null);
    }

    public FlowManager(CamelContext context, InstalledFlowsManager installedFlowsManager) {
        this.context = context;
        this.managedContext = context.getCamelContextExtension().getContextPlugin(ManagedCamelContext.class);
        this.installedFlowsManager = installedFlowsManager;
    }

    /** Uses this key for ENC(...) values when ASSIMBLY_ENCRYPTION_SECRET isn't set; with it set, this does nothing. */
    public void setFallbackEncryptionUtil(EncryptionUtil fallback) {
        if (!hasEncryptionSecret()) {
            encryptionUtil.set(fallback);
        }
    }

    /** The key a Flow's ENC(...) values are decrypted with: ASSIMBLY_ENCRYPTION_SECRET when it is set, otherwise the fallback. */
    public EncryptionUtil getEncryptionUtil() {
        return encryptionUtil.get();
    }

    private boolean hasEncryptionSecret() {
        return encryptionSecret != null;
    }

    public FlowLoaderReport loadFlow(String flowId, TreeMap<String, String> properties) {
        return loadFlow(flowId, properties, true);
    }

    /** @param autoStart false = paused restore (routes stay stopped) */
    public FlowLoaderReport loadFlow(String flowId, TreeMap<String, String> properties, boolean autoStart) {

        String version = setProperty(properties,PROPERTY_FLOW_VERSION,"0");

        FlowLoaderReport report = new FlowLoaderReport(flowId, flowId, version);

        try {

            initializeSecurity(flowId, properties);
            createConnections(properties);

            // Block consumers when adding into an already-started context
            Boolean previousContextAutoStartup = null;
            if (!autoStart && context.getStatus().isStarted()) {
                previousContextAutoStartup = context.isAutoStartup();
                context.setAutoStartup(false);
            }

            try {
                FlowLoader flow = new FlowLoader(properties, report, encryptionUtil.get());
                flow.addRoutesToCamelContext(context);

                if (!flow.isFlowLoaded()) {
                    removeFlowLeftovers(flowId);
                    return finishReport(report, flowId, "start", "Start flow failed", "error","failed");
                }

                if (!autoStart) {
                    disableFlowAutoStartup(flowId);
                }

                String event = autoStart ? "start" : "pause";
                String message = autoStart ? "Started flow successfully" : "Loaded paused flow successfully";
                return finishReport(report, flowId, event, message, "info","success");
            } finally {
                if (previousContextAutoStartup != null) {
                    context.setAutoStartup(previousContextAutoStartup);
                }
            }

        } catch (Exception e) {
            log.error("Load flow failed: ", e);
            removeFlowLeftovers(flowId);
            return finishReport(report, flowId, "start", e.getMessage(), "error","failed");
        }

    }

    /** Removes what a flow that failed to load left in the context: its routes and their definitions. */
    private void removeFlowLeftovers(String flowId) {
        try {
            if (hasFlow(flowId)) {
                stopFlow(flowId, STOP_TIMEOUT, false);
            }
            ModelCamelContext modelContext = (ModelCamelContext) context;
            List<RouteDefinition> definitions = modelContext.getRouteDefinitions().stream()
                    .filter(definition -> belongsToFlow(definition, flowId))
                    .toList();
            if (!definitions.isEmpty()) {
                modelContext.removeRouteDefinitions(definitions);
            }
        } catch (Exception e) {
            log.warn("Removing the routes of a flow that failed to load failed | flowid={}", flowId, e);
        }
    }

    /** Mark route definitions autoStartup=false (live routes may not exist yet). */
    private void disableFlowAutoStartup(String flowId) {
        ModelCamelContext modelContext = (ModelCamelContext) context;
        int marked = 0;
        for (RouteDefinition definition : modelContext.getRouteDefinitions()) {
            if (belongsToFlow(definition, flowId)) {
                definition.setAutoStartup("false");
                marked++;
            }
        }
        if (marked == 0) {
            log.warn("No route definitions found to disable autoStartup | flowid={}", flowId);
        } else {
            log.info("Disabled autoStartup for {} route definition(s) | flowid={}", marked, flowId);
        }
    }

    private static boolean belongsToFlow(RouteDefinition definition, String flowId) {
        if (definition == null || flowId == null) {
            return false;
        }
        if (flowId.equals(definition.getGroup())) {
            return true;
        }
        String routeId = definition.getId();
        return routeId != null && (routeId.equals(flowId) || routeId.startsWith(flowId + "-"));
    }

    /** Stop any index-paused flow that still became active after context start. */
    public void enforceDesiredPausedFlows() {
        if (installedFlowsManager == null) {
            return;
        }
        installedFlowsManager.getAll().forEach((flowId, entry) -> {
            if (entry != null && entry.isPaused()) {
                stopLiveRoutes(flowId);
            }
        });
    }

    private void stopLiveRoutes(String flowId) {
        RouteController routeController = context.getRouteController();
        for (Route route : getRoutesByFlowId(flowId)) {
            String routeId = route.getId();
            try {
                ServiceStatus routeStatus = routeController.getRouteStatus(routeId);
                if (routeStatus != null && !routeStatus.isStopped()) {
                    routeController.stopRoute(routeId, STOP_TIMEOUT, TimeUnit.MILLISECONDS);
                    log.info("Stopped paused flow route after context start | flowid={} | routeid={}",
                            flowId, routeId);
                }
            } catch (Exception e) {
                log.warn("Failed to stop paused flow route | flowid={} | routeid={}", flowId, routeId, e);
            }
        }
    }

    // A flow whose security can't be set up fails to load, instead of running without it
    private void initializeSecurity(String flowId, TreeMap<String, String> properties) throws Exception {
        if (properties.containsKey("security.as2")) {
            log.info("Initialize AS2 Inbound security");
            initializeAs2InboundSecurity(flowId, properties);
        }
        if (properties.containsKey("security.email")) {
            log.info("Initialize oauth2 email authenticator");
            initializeOAuth2EmailAuthenticator(flowId, properties);
        }
        if (properties.containsKey("security.mutualtls")) {
            log.info("Initialize Mutual TLS");
            initializeMutualTLS(properties);
        }
    }

    public boolean hasFlow(String flowId) {

        List<Route> routes = context.getRoutesByGroup(flowId);

        return !routes.isEmpty();

    }

    /** Marks cached flows as waiting to be restored, so they show as "restarting" until they are. */
    public void markToRestore(Collection<String> flowIds) {
        flowsToRestore.addAll(flowIds);
    }

    /** The flow is restored, failed, or no longer cached: it no longer shows as "restarting". */
    public void restoreDone(String flowId) {
        flowsToRestore.remove(flowId);
    }

    /** The flow's install, start or restore failed: it shows as "failed" until it starts, stops or is uninstalled. */
    public void markFailed(String flowId) {
        failedFlows.add(flowId);
    }

    /** The flow started, stopped or was uninstalled. Returns true when it was marked as failed. */
    public boolean clearFailed(String flowId) {
        return failedFlows.remove(flowId);
    }

    public Set<String> getFailedFlowIds() {
        return Set.copyOf(failedFlows);
    }

    /** Restores one cached flow; a flow that fails is logged and left out. Returns false when it failed. */
    public boolean restoreFlow(String flowId, TreeMap<String, String> flowProps) {

        if (hasFlow(flowId)) {
            log.info("Flow already runs, not restoring it | flowid={}", flowId);
            return true;
        }

        try {
            InstalledFlowsManager.FlowEntry entry = installedFlowsManager != null ? installedFlowsManager.get(flowId) : null;
            FlowLoaderReport report;
            if (entry != null) {
                boolean autoStart = !entry.isPaused();
                report = loadFlow(flowId, flowProps, autoStart);
                if (report.isStatusSuccess()) {
                    log.info(autoStart ? "Started flow: {}" : "Restored paused flow: {}", flowId);
                }
            } else if (installedFlowsManager != null) {
                // Legacy pause: in cache but not in index
                report = loadFlow(flowId, flowProps, false);
                installedFlowsManager.register(
                        flowId,
                        flowProps.getOrDefault(PROPERTY_FLOW_VERSION, "0"),
                        flowProps.getOrDefault(PROPERTY_FLOW_TENANT, "0"),
                        InstalledFlowsManager.FlowEntry.STATUS_PAUSED);
                if (report.isStatusSuccess()) {
                    log.info("Restored legacy paused flow: {}", flowId);
                }
            } else {
                log.info("Skipping flow not in installed index: {}", flowId);
                return true;
            }

            if (!report.isStatusSuccess()) {
                logFailedRestore(flowId, flowProps, report.getErrorMessage());
                markFailed(flowId);
                return false;
            }
            clearFailed(flowId);
            return true;
        } catch (Exception e) {
            logFailedRestore(flowId, flowProps, e.getMessage());
            markFailed(flowId);
            return false;
        }

    }

    private void logFailedRestore(String flowId, TreeMap<String, String> flowProps, @Nullable String message) {
        log.error("Restore flow failed, the flow is left out | flowid={} | name={} | error={}",
                flowId, flowProps.getOrDefault(PROPERTY_FLOW_NAME, flowId), StringUtils.defaultIfEmpty(message, "unknown error"));
    }

    public String restartAllFlows(ConcurrentMap<String, TreeMap<String, String>> flowsMap) {

        log.info("Restarting all flows");

        flowsMap.forEach((flowId, flowProps) -> {
            try {
                loadFlow(flowId, flowProps);
                log.info("Restarted flow: {}", flowId);
            } catch (Exception e) {
                log.error("Restart flow failed | flowid={}", flowId, e);
            }
        });

        return "restarted";
    }

    public String stopAllFlows(ConcurrentMap<String, TreeMap<String, String>> flowsMap) {
        log.info("Stopping all flows");

        flowsMap.forEach((flowId, _) -> {
            try {
                stopFlow(flowId, 250, false);
                log.info("Stopped flow: {}", flowId);
            } catch (Exception e) {
                log.error("Stop flow failed | flowid={}", flowId, e);
            }
        });

        return FlowStatus.STOPPED.toString();
    }

    public String installRoute(String routeId, String route) {

        FlowLoaderReport report = new FlowLoaderReport(routeId, routeId, "0");

        try {
            String routeXml = route.startsWith("<route")
                    ? route
                    : new XMLFileConfiguration().getRouteConfiguration(route);

            RouteLoader routeLoader = new RouteLoader(routeId, routeXml, report);

            routeLoader.addRoutesToCamelContext(context);

            String result = routeLoader.getReport();

            return finishReport(report, routeId, "start", result, "info", "success").getReport();

        } catch (Exception e) {
            return finishReport(report, routeId, "start", "Route install failed | error=" + e.getMessage(), "error", "failed").getReport();
        }
    }

    public FlowLoaderReport startFlow(String flowId, TreeMap<String, String> flowProperties, long timeout) {

        if (hasFlow(flowId)) {
            stopFlow(flowId, timeout, false);
        }

        return loadFlow(flowId, flowProperties);

    }

    public FlowLoaderReport restartFlow(String flowId, TreeMap<String, String> flowProperties, long timeout) {
        return startFlow(flowId, flowProperties, timeout);
    }

    public String stopFlow(String flowid, long timeout) {
        return stopFlow(flowid, timeout, true);
    }

    public String stopFlow(String flowId, long timeout, boolean enableReport) {

        if (!hasFlow(flowId)) {
            FlowLoaderReport report = new FlowLoaderReport(flowId, flowId,"0");
            String errorMessage = "Flow is not installed";
            return  finishReport(report, flowId, "stop", errorMessage, "error","failed").getReport();
        }

        try {
            // gracefully shutdown routes using startup order
            List<RouteStartupOrder> routeStartupOrders = getRoutesStartupOrderByFlowId(flowId);
            context.getShutdownStrategy().shutdown(context, routeStartupOrders, timeout, TimeUnit.MILLISECONDS);
            for (RouteStartupOrder routeStartupOrder : routeStartupOrders) {
                context.removeRoute(routeStartupOrder.getRoute().getId());
            }

            // remove leftover routes
            List<String> leftoverRoutes = getAllRoutesByFlowId(flowId);
            if (!leftoverRoutes.isEmpty()) {
                for (String routeId : leftoverRoutes) {
                    removeRoute(routeId);
                }
            }

            if (enableReport) {
                FlowLoaderReport report = new FlowLoaderReport(flowId, flowId, "0");
                return finishReport(report, flowId, "stop", "Stopped flow successfully", "info" ,"success").getReport();
            }

        } catch (Exception e) {

            log.error("Stop flow failed. | flowid={}", flowId, e);

            if (enableReport) {
                FlowLoaderReport report = new FlowLoaderReport(flowId, flowId,"0");
                return finishReport(report, flowId, "stop", "Stop flow failed | error=" + e.getMessage(), "error","failed").getReport();
            }

        }

        return FlowStatus.STOPPED.toString();

    }

    private void removeRoute(String routeId) {
        try {
            if (context.getRoute(routeId) != null) {
                context.getRouteController().stopRoute(routeId, STOP_TIMEOUT, TimeUnit.MILLISECONDS);
                context.removeRoute(routeId);
            }
        } catch (Exception e) {
            log.error("Error removing route: {} Error message: {}", routeId, e.getMessage());
        }
    }

    public FlowLoaderReport pauseFlow(String flowId) {

        FlowLoaderReport report = new FlowLoaderReport(flowId, flowId,"0");

        if (!hasFlow(flowId)) {
            String errorMessage = "Flow is not installed";
            return  finishReport(report, flowId, "pause", errorMessage, "error","failed");
        }

        RouteController routeController = context.getRouteController();
        List<Route> routeList = getRoutesByFlowId(flowId);

        for (Route route : routeList) {
            ServiceStatus routeStatus = routeController.getRouteStatus(route.getId());
            if (routeStatus == null || !routeStatus.isSuspendable()) {
                return finishReport(report, flowId, "pause", "Flow isn't suspendable (Step " + route.getId() + ")", "error","failed");
            }
        }

        try {

            for (Route route : routeList) {
                String routeId = route.getId();
                routeController.suspendRoute(routeId);
            }

            return finishReport(report, flowId, "pause", "Paused flow successfully", "info","success");

        } catch (Exception e) {
            log.error("Pause flow failed. | flowid={}", flowId, e);
            stopFlow(flowId, STOP_TIMEOUT); //Stop flow if one of the routes cannot be paused.
            return finishReport(report, flowId, "pause", e.getMessage(), "error","failed");
        }

    }

    public FlowLoaderReport resumeFlow(String flowId, TreeMap<String, String> flowProperties) {

        FlowLoaderReport report = new FlowLoaderReport(flowId, flowId, "0");

        if (!hasFlow(flowId)) {
            return finishReport(report, flowId, "resume", "Flow is not installed", "error","failed");
        }

        try {
            RouteController routeController = context.getRouteController();
            List<Route> routeList = getRoutesByFlowId(flowId);

            // Restored paused routes are Stopped, not Suspended
            boolean needsStart = routeList.stream()
                    .map(route -> routeController.getRouteStatus(route.getId()))
                    .anyMatch(routeStatus -> routeStatus != null && routeStatus.isStopped());

            if (needsStart) {
                FlowLoaderReport startReport = startFlow(flowId, flowProperties, STOP_TIMEOUT);
                if (startReport.isStatusSuccess()) {
                    return finishReport(report, flowId, "resume", "Resumed flow successfully", "info","success");
                }
                return startReport;
            }

            for (Route route : routeList) {
                String routeId = route.getId();
                ServiceStatus routeStatus = routeController.getRouteStatus(routeId);
                if (routeStatus != null && routeStatus.isSuspended()) {
                    routeController.resumeRoute(routeId);
                    log.info("Resumed flow  | flowid={} | stepid={}", flowId, routeId);
                }
            }

            return finishReport(report, flowId, "resume", "Resumed flow successfully", "info","success");

        } catch (Exception e) {
            log.error("Resume flow {} failed.", flowId, e);
            return finishReport(report, flowId, "resume", e.getMessage(), "error", "failed");
        }

    }

    public String testFlow(String flowId) {

        JSONObject json = new JSONObject();
        JSONObject test = new JSONObject();

        try(FluentProducerTemplate template = context.createFluentProducerTemplate()) {

            Message message = template
                    .to("sync:" + flowId)
                    .request(Message.class);

            JSONObject headers = new JSONObject();
            Map<String, Object> headersMap = message.getHeaders();
            for (Map.Entry<String, Object> header : headersMap.entrySet()) {
                headers.put(header.getKey(),header.getValue());
            }

            test.put("body",message.getBody(String.class));
            test.put("headers",headers);
            test.put("passed",true);


        } catch (Exception e) {
            test.put("passed",false);
            test.put("message",e.getMessage());
            log.error("Test flow failed. | flowid={}", flowId, e);
        }

        // Build final response
        json.put("test", test);

        return json.toString(2);

    }

    public FlowLoaderReport finishReport(FlowLoaderReport report, String flowid, String event, String message, String messageType, String status) {

        String eventCapitalized = StringUtils.capitalize(event);

        if (messageType.equalsIgnoreCase("error")) {
            log.error("{} flow failed | flowid={} message={}", eventCapitalized, flowid, message);
        } else if (messageType.equalsIgnoreCase("warning")) {
            log.warn("{} flow failed | flowid={} message={}", eventCapitalized, flowid, message);
        } else {
            log.info("{} | flowid={}", message, flowid);
        }

        report.finishReport(event, message, status);

        return report;

    }

    public boolean isFlowStarted(String flowid) {

        RouteController routeController = context.getRouteController();

        if (hasFlow(flowid)) {
            ServiceStatus serviceStatus = null;
            List<Route> routes = getRoutesByFlowId(flowid);

            for (Route route : routes) {
                serviceStatus = routeController.getRouteStatus(route.getId());
                if (serviceStatus == null || !serviceStatus.isStarted()) {
                    return false;
                }
            }
            return serviceStatus != null;
        } else {
            return false;
        }

    }

    public String getFlowStatus(String id) {

        RouteController routeController = context.getRouteController();

        String flowStatus;
        if (hasFlow(id)) {
            try {
                List<Route> routesList = getRoutesByFlowId(id);
                if (routesList.isEmpty()) {
                    flowStatus = FlowStatus.UNCONFIGURED.toString();
                } else {
                    String flowId = routesList.getFirst().getId();
                    ServiceStatus serviceStatus = routeController.getRouteStatus(flowId);
                    flowStatus = serviceStatus.toString().toLowerCase();
                    // Index paused + Camel stopped → suspended
                    if ("stopped".equals(flowStatus) && isDesiredPaused(id)) {
                        flowStatus = "suspended";
                    }
                }
            } catch (Exception e) {
                log.error("Get status flow {} failed.", id, e);

                flowStatus = FlowStatus.ERROR.toString();
            }

        } else if (flowsToRestore.contains(id)) {
            flowStatus = FlowStatus.RESTARTING.toString();
        } else if (failedFlows.contains(id)) {
            flowStatus = FlowStatus.FAILED.toString();
        } else {
            flowStatus = FlowStatus.UNCONFIGURED.toString();
        }

        return flowStatus;

    }

    private boolean isDesiredPaused(String flowId) {
        if (installedFlowsManager == null) {
            return false;
        }
        InstalledFlowsManager.FlowEntry entry = installedFlowsManager.get(flowId);
        return entry != null && entry.isPaused();
    }

    public String getFlowUptime(String flowId) {

        String flowUptime;
        if (hasFlow(flowId)) {
            Route route = getRoutesByFlowId(flowId).getFirst();
            flowUptime = route.getUptime();
        } else {
            flowUptime = "0";
        }

        return flowUptime;
    }

    public String getFlowLastError(String id) {

        List<Route> routeList = getRoutesByFlowId(id);
        StringBuilder sb = new StringBuilder();

        for (Route r : routeList) {

            String routeId = r.getId();
            ManagedRouteMBean route = managedContext.getManagedRoute(routeId);

            if (route != null) {
                RouteError lastError = route.getLastError();
                if (lastError != null) {
                    sb.append("RouteID: ")
                    .append(routeId)
                    .append("Error: ")
                    .append(lastError)
                    .append(';');
                }
            }
        }
        String flowInfo;
        if (sb.isEmpty()) {
            flowInfo = "0";
        } else {
            flowInfo = sb.toString();
        }

        return flowInfo;
    }

    public String getFlowAlertsLog(String id, Integer numberOfEntries) throws Exception {
        return readFlowLog("alerts", id, numberOfEntries);
    }

    // Reads today's log of a flow: <base>/<type>/<flowId>/<date>_<type>.log
    private String readFlowLog(String type, String flowId, Integer numberOfEntries) throws IOException {

        String today = LocalDate.now(ZoneId.systemDefault()).format(LOG_FILE_DATE);
        Path logDirectory = Path.of(baseDir, type).normalize();
        Path logFile = logDirectory.resolve(flowId).resolve(today + "_" + type + ".log").normalize();

        // the flow id comes from the caller and must not point outside the log directory
        if (!logFile.startsWith(logDirectory)) {
            throw new IllegalArgumentException("Invalid flow id: " + flowId);
        }

        File file = logFile.toFile();
        if (!file.exists()) {
            return "0";
        }

        List<String> lines = FileUtils.readLines(file, StandardCharsets.UTF_8);
        if (numberOfEntries != null && numberOfEntries < lines.size()) {
            lines = lines.subList(lines.size() - numberOfEntries, lines.size());
        }
        return StringUtils.join(lines, ',');
    }

    public TreeMap<String, String> getIntegrationAlertsCount(ConcurrentMap<String, TreeMap<String, String>> flowsMap) {

        TreeMap<String, String> numberOfEntriesList = new TreeMap<>();

        flowsMap.forEach((flowId, _) -> {
            try {
                long numberOfEntries = getFlowAlertsCount(flowId);
                numberOfEntriesList.put(flowId, Long.toString(numberOfEntries));
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });

        return numberOfEntriesList;

    }

    public long getFlowAlertsCount(String flowId) {

        ManagedRouteGroupMBean managedRouteGroup = managedContext.getManagedRouteGroup(flowId);

        if (managedRouteGroup == null){
            return 0;
        }

        return managedRouteGroup.getExchangesFailed() + managedRouteGroup.getFailuresHandled();

    }

    public String getFlowEventsLog(String id, Integer numberOfEntries) throws Exception {
        return readFlowLog("events", id, numberOfEntries);
    }

    public Set<String> getListOfFlowIds(String filter) {
        return context.getRoutes().stream()
                .map(route -> {
                    String flowId = route.getGroup();
                    if (flowId == null || flowId.isEmpty()) {
                        return StringUtils.substringBefore(route.getId(), "-");
                    }
                    return flowId;
                })
                .filter(flowId -> flowId != null && !flowId.isEmpty())
                .distinct()
                .filter(flowId -> filter == null || filter.isEmpty() || getFlowStatus(flowId).equalsIgnoreCase(filter))
                .collect(Collectors.toSet());
    }

    public String getListOfFlows(String filter, String mediaType) {

        Set<String> flowIds = getListOfFlowIds(filter);

        JSONArray flowsArray = new JSONArray();

        for (String flowId : flowIds) {
            JSONObject flowObject = new JSONObject();
            flowObject.put("id", flowId);
            flowsArray.put(flowObject);
        }

        String result = flowsArray.toString();

        if (mediaType.contains("xml")) {
            JSONObject flowsObject = new JSONObject();
            JSONObject flowObject = new JSONObject();
            flowObject.put("flow", flowsArray);
            flowsObject.put("flows", flowObject);
            result = DocConverter.jsonToXml(flowsObject.toString());
        }

        return result;

    }

    public String getFlowInfo(String flowId, String mediaType, ConcurrentMap<String, TreeMap<String, String>> flowsMap) {

        TreeMap<String, String> flowProperties = flowsMap.get(flowId);

        JSONObject json = new JSONObject();
        JSONObject flow = new JSONObject();

        if (flowProperties != null) {
            flow.put("id", flowProperties.get(PROPERTY_ID));
            flow.put("name", flowProperties.get(PROPERTY_FLOW_NAME));
            flow.put("isRunning", isFlowStarted(flowId));
            flow.put("status", getFlowStatus(flowId));
            flow.put("version", setProperty(flowProperties,PROPERTY_FLOW_VERSION,"0"));
            flow.put("environment", setProperty(flowProperties,PROPERTY_FLOW_ENVIRONMENT,null));
            flow.put("tenant", setProperty(flowProperties,PROPERTY_FLOW_TENANT,null));
            flow.put("uptime", getFlowUptime(flowId));
        } else {
            flow.put("id", flowId);
            flow.put("isRunning", false);
            flow.put("status", getFlowStatus(flowId));
        }

        json.put("flow", flow);

        String integrationInfo = json.toString(4);
        if (mediaType.contains("xml")) {
            integrationInfo = DocConverter.jsonToXml(integrationInfo);
        }

        return integrationInfo;

    }

    public String getListOfFlowsDetails(String filter, String mediaType, ConcurrentMap<String, TreeMap<String, String>> flowsMap) {

        Set<String> flowIds = getListOfFlowIds(filter);

        JSONArray flowsArray = new JSONArray();

        for (String flowId : flowIds) {
            JSONObject flowObject = new JSONObject(getFlowInfo(flowId, "application/json", flowsMap));
            flowsArray.put(flowObject);
        }

        String result = flowsArray.toString();

        if (mediaType.contains("xml")) {
            JSONObject flowsObject = new JSONObject();
            JSONObject flowObject = new JSONObject();
            flowObject.put("flow", flowsArray);
            flowsObject.put("flows", flowObject);
            result = DocConverter.jsonToXml(flowsObject.toString());
        }

        return result;

    }

    public String getErrors(int maxNumberOfEntries, String mediaType) {

        ErrorRegistry errorRegistry = context.getErrorRegistry();

        Collection<BacklogErrorEventMessage> errorEventMessages = errorRegistry.browse(maxNumberOfEntries);

        String result = errorEventMessageToJson(errorEventMessages);

        if (mediaType.contains("xml")) {
            result = DocConverter.jsonToXml(result);
        }

        return result;

    }

    public String getFlowErrors(String flowId, int maxNumberOfEntries, String mediaType) {

        ErrorRegistry errorRegistry = context.getErrorRegistry();

        Collection<BacklogErrorEventMessage> errorEventMessages = errorRegistry.browse();

        String result = errorEventMessageToJson(
                errorEventMessages.stream()
                        .filter(msg -> flowId.equals(msg.getRouteGroup()))
                        .limit(maxNumberOfEntries)
                        .toList()
        );

        if (mediaType.contains("xml")) {
            result = DocConverter.jsonToXml(result);
        }

        return result;

    }

    public String getStepErrors(String flowId, String stepId, int maxNumberOfEntries, String mediaType) {

        ErrorRegistry errorRegistry = context.getErrorRegistry();
        ErrorRegistryView errorRegistryView = errorRegistry.forRoute(flowId + "-" + stepId);

        Collection<BacklogErrorEventMessage> errorEventMessages = errorRegistryView.browse(maxNumberOfEntries);

        String result = errorEventMessageToJson(errorEventMessages);

        if (mediaType.contains("xml")) {
            result = DocConverter.jsonToXml(result);
        }

        return result;

    }

    public String getErrorByUid(String flowId, String stepId, long uid, String mediaType) {

        ErrorRegistry errorRegistry = context.getErrorRegistry();

        ErrorRegistryView errorRegistryView = errorRegistry.forRoute(flowId + "-" + stepId);
        
        Collection<BacklogErrorEventMessage> errorEventMessages = errorRegistryView.browse();

        Optional<BacklogErrorEventMessage> matchingMessage = errorEventMessages.stream()
                .filter(msg -> uid == msg.getUid())
                .findFirst();

        String result = matchingMessage
                .map(msg -> msg.toJSon(4))
                .orElse("{}");

        if (mediaType.contains("xml")) {
            result = DocConverter.jsonToXml(result);
        }

        return result;

    }

    private String errorEventMessageToJson(Collection<BacklogErrorEventMessage> errorEventMessages) {

        ArrayNode arrayNode = mapper.createArrayNode();

        for (BacklogErrorEventMessage errorEventMessage : errorEventMessages) {

            ObjectNode node = mapper.createObjectNode();
            node.put("uid", errorEventMessage.getUid());
            node.put("flowId", errorEventMessage.getRouteGroup());
            node.put("stepId", StringUtils.substringAfter(errorEventMessage.getRouteId(),errorEventMessage.getRouteGroup() + "-"));
            node.put("tenant", context.getVariable("group:" + errorEventMessage.getRouteGroup() + ":MetaData.TenantName",String.class));
            node.put("timestamp", errorEventMessage.getTimestamp());
            node.put("exceptionMessage", errorEventMessage.getExceptionMessage());
            node.put("exceptionType", errorEventMessage.getExceptionType());
            // the Camel node that failed (not the onException handling it) and its source location
            node.put("nodeId", errorEventMessage.getToNode());
            node.put("location", errorEventMessage.getLocation());
            node.put("endpointUri", errorEventMessage.getEndpointUri());
            node.put("exchangeId", errorEventMessage.getExchangeId());
            node.put("handled", errorEventMessage.isHandled());
            // identical errors are collapsed into one entry
            node.put("repeatCount", errorEventMessage.getRepeatCount());
            node.put("repeatFirstTimestamp", errorEventMessage.getRepeatFirstTimestamp());
            node.put("repeatLastTimestamp", errorEventMessage.getRepeatLastTimestamp());

            arrayNode.add(node);
        }

        return mapper.writeValueAsString(arrayNode);
    }


    public String setFlowId(String filename, String configuration) throws Exception {

        return IntegrationUtil.isXML(configuration) ? getFlowId(filename, configuration) : filename;

    }

    public String getFlowId(String filename, String configurationUTF8) throws Exception {

        String flowId = "";
        Document doc = StringConverter.stringToDoc(configurationUTF8);
        XPath xPath = XPathFactory.newInstance().newXPath();
        // The file name is bound as a variable, so it can't change the expression (XPath injection)
        xPath.setXPathVariableResolver(_ -> filename);

        String root = doc.getDocumentElement().getTagName();

        switch (root) {
            case "dil", "integrations", "flows", "flow" -> {
                flowId = xPath.evaluate("//flows/flow[id=$filename]/id", doc);
                if (flowId == null || flowId.isEmpty()) {
                    flowId = xPath.evaluate("//flow[1]/id", doc);
                }
            }
            case "camelContext" -> flowId = xPath.evaluate("/camelContext/@id", doc);
            case "routes" -> flowId = xPath.evaluate("/routes/@id", doc);
            default ->
                    log.error("Unknown configuration. Either a DIL file (starting with a <dil> element) or Camel file (starting with <routes> element) is expected");
        }

        return flowId;

    }

    public boolean removeFlow(String flowId) throws Exception {

        List<Route> routes = getRoutesByFlowId(flowId);

        if (routes == null || routes.isEmpty()) {
            return false;
        }

        for (Route route : routes) {
            context.removeRoute(route.getId()); // ← use actual route ID
        }

        return true;
    }

    public List<Route> getRoutesByFlowId(String id) {

        List<Route> routes = context.getRoutesByGroup(id);

        if(!routes.isEmpty()){
            return routes;
        }

        return context.getRoutes().stream().filter(r -> isRouteOfFlow(r, id)).toList();

    }

    // A route id is <flowId>-<stepId>. Matching on the flow id as prefix alone would also match flow 10 for flow 1.
    private static boolean isRouteOfFlow(Route route, String flowId) {
        String routeId = route.getId();
        return flowId.equals(route.getGroup()) || routeId.equals(flowId) || routeId.startsWith(flowId + "-");
    }

    private List<RouteStartupOrder> getRoutesStartupOrderByFlowId(String id) {
        List<RouteStartupOrder> routeStartupOrder = context.getCamelContextExtension().getRouteStartupOrder();
        return routeStartupOrder.stream().filter(r -> isRouteOfFlow(r.getRoute(), id)).toList();
    }

    private List<String> getAllRoutesByFlowId(String id) {
        return getRoutesByFlowId(id).stream().map(Route::getId).toList();
    }

    public Component getComponent(List<Class<?>> classes, String scheme) {

        Component component = null;
        for (Class<?> classToLoad : classes) {
            String className = classToLoad.getName().toLowerCase();
            if (className.endsWith(scheme + "component")) {
                try {
                    component = (Component) classToLoad.getDeclaredConstructor().newInstance();
                    break; // Exit loop once a match is found
                } catch (InstantiationException | IllegalAccessException |
                         InvocationTargetException | NoSuchMethodException e) {
                    throw new RuntimeException("Failed to instantiate component: " + className, e);
                }
            }
        }

        return component;
    }

    // Dynamically initializes and registers route-specific SSL contexts for Mutual TLS client authentication.
    private void initializeMutualTLS(TreeMap<String, String> properties) throws Exception {

        for (Map.Entry<String, String> entry : properties.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();

            if (key.startsWith("route") && value.contains("<setProperty name=\"httpMutualSSL\">") &&
                        value.contains("<constant>true</constant>")) {

                    String routeId = extractRouteIdFromKey(key);

                    // Parse XML snippet in value to extract resource and authPassword
                    String keystoreResource = extractPropertyValue(value, "resource");
                    String keystorePassword = extractPropertyValue(value, "authPassword");

                    if (keystoreResource != null && !keystoreResource.isEmpty() &&
                            keystorePassword != null && !keystorePassword.isEmpty()) {

                        String contextId = "mutualSslContext_" + routeId;

                        SSLManager sslManager = new SSLManager();
                        sslManager.setMutualSslContext(contextId, this.context.getRegistry(SimpleRegistry.class), keystoreResource, keystorePassword);
                    }
                }

        }
    }

    // Simple method to extract <setProperty name="X"><constant>VALUE</constant></setProperty>
    private String extractPropertyValue(String xmlSnippet, String propertyName) {
        String startTag = "<setProperty name=\"" + propertyName + "\">";
        int startIdx = xmlSnippet.indexOf(startTag);
        if (startIdx == -1) return null;
        int constStart = xmlSnippet.indexOf("<constant>", startIdx);
        int constEnd = xmlSnippet.indexOf("</constant>", constStart);
        if (constStart == -1 || constEnd == -1) return null;
        return xmlSnippet.substring(constStart + "<constant>".length(), constEnd).trim();
    }

    // Extracts the route ID by taking the segment immediately following 'route.' from a key string.
    private String extractRouteIdFromKey(String key) {
        if (key == null || !key.startsWith("route.")) {
            return null;
        }
        String[] parts = key.split("\\.");
        if (parts.length >= 2) {
            return parts[1];
        }
        return null;
    }

    private void initializeOAuth2EmailAuthenticator(String flowId, TreeMap<String, String> properties) throws Exception {

        for (Map.Entry<String, String> entry : properties.entrySet()) {
            if (isRouteTemplate(entry, "smtp-action") || isRouteTemplate(entry, "imaps-source")) {
                configureOAuth2EmailAuthenticator(flowId, entry);
            }
        }
    }

    private void configureOAuth2EmailAuthenticator(String flowId, Map.Entry<String, String> entry) throws Exception {

        boolean isConsumer = entry.getValue().contains("routeTemplateRef=\"imaps-source\"");

        Document doc = parseXml(entry.getValue());
        Element templatedRoute = findTemplatedRoute(doc);
        if (templatedRoute == null) {
            return;
        }

        Map<String, Element> paramElements = collectParameterElements(templatedRoute);
        Map<String, String> allParams = readParameterValues(paramElements);

        String username = cleanRaw(allParams.get("username"));
        String tenantDbName = cleanRaw(allParams.get("tenantDbName"));

        String accessToken = allParams.get("accessToken");
        if (accessToken != null && accessToken.startsWith("RAW(") && accessToken.endsWith(")")) {
            accessToken = accessToken.substring(4, accessToken.length() - 1);
        }
        accessToken = decryptAccessToken(accessToken);

        if (StringUtils.isAnyEmpty(username, accessToken, tenantDbName)) {
            log.warn("Skipped OAuth2 email authenticator, missing username/accessToken/tenantDbName | key={}", entry.getKey());
            return;
        }

        // ---------- Build & bind the Authenticator ----------
        // Token is resolved lazily (per connection attempt) so refresh works without
        // rebuilding the bean - see OAuth2MailAuthenticator below.
        // The same id on every load of the flow, so a restart replaces the bean instead of adding one
        String beanId = "mailAuth-" + flowId + "-" + entry.getKey();

        MailAuthenticator authenticator = new OAuth2MailAuthenticator(username, accessToken, tenantDbName, isConsumer);
        context.getRegistry().bind(beanId, authenticator);

        // ---------- Wire it in as a real Kamelet property, not into "options" ----------
        setOrCreateParameter(doc, templatedRoute, paramElements, "authenticator", "#" + beanId);
        setOrCreateParameter(doc, templatedRoute, paramElements, "authMechanisms", "XOAUTH2");
        setOrCreateParameter(doc, templatedRoute, paramElements, "authEnabled", "true");

        entry.setValue(serializeXml(doc));
    }

    private static boolean isRouteTemplate(Map.Entry<String, String> entry, String templateRef) {
        return entry.getKey().endsWith(".routetemplate")
                && entry.getValue().contains("routeTemplateRef=\"" + templateRef + "\"");
    }

    static Document parseXml(String xml) throws ParserConfigurationException, SAXException, IOException {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(true);
        // A route template never needs a DOCTYPE; disallowing it prevents XXE
        dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return dbf.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
    }

    private static Element findTemplatedRoute(Document doc) {
        return (Element) doc.getDocumentElement().getElementsByTagNameNS("*", "templatedRoute").item(0);
    }

    private static Map<String, Element> collectParameterElements(Element templatedRoute) {
        Map<String, Element> paramElements = new LinkedHashMap<>();
        NodeList params = templatedRoute.getElementsByTagNameNS("*", "parameter");

        for (int i = 0; i < params.getLength(); i++) {
            Element p = (Element) params.item(i);
            paramElements.put(p.getAttribute("name"), p);
        }
        return paramElements;
    }

    private static Map<String, String> readParameterValues(Map<String, Element> paramElements) {
        Map<String, String> allParams = new LinkedHashMap<>();
        for (Map.Entry<String, Element> e : paramElements.entrySet()) {
            String value = e.getValue().getAttribute("value").replace("&amp;", "&").trim();
            allParams.put(e.getKey(), value);
        }
        return allParams;
    }

    private static String serializeXml(Document doc) throws TransformerException {
        Transformer tf = TransformerFactory.newInstance().newTransformer();
        tf.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
        tf.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "no");

        StringWriter sw = new StringWriter();
        tf.transform(new DOMSource(doc), new StreamResult(sw));
        return sw.toString();
    }

    private void setOrCreateParameter(Document doc, Element templatedRoute,
                                      Map<String, Element> paramElements,
                                      String name, String value) {
        if (paramElements.containsKey(name)) {
            paramElements.get(name).setAttribute("value", value);
        } else {
            Element param = doc.createElementNS(templatedRoute.getNamespaceURI(), "parameter");
            param.setAttribute("name", name);
            param.setAttribute("value", value);
            templatedRoute.appendChild(param);
            paramElements.put(name, param);
        }
    }

    // The token itself is never logged
    private @Nullable String decryptAccessToken(String accessToken) {
        EncryptionUtil decryptor = encryptionUtil.get();
        if (decryptor == null) {
            log.warn("No encryption key is set, using the accessToken as is");
            return accessToken;
        }
        try {
            return decryptor.decrypt(accessToken);
        } catch (Exception e) {
            log.error("Could not decrypt the accessToken, using it as is", e);
            return accessToken;
        }
    }

    void initializeAs2InboundSecurity(String flowId, TreeMap<String, String> properties) throws Exception {

        for (Map.Entry<String, String> entry : properties.entrySet()) {
            if (isRouteTemplate(entry, "as2-source")) {
                configureAs2InboundSecurity(flowId, entry);
            }
        }
    }

    private void configureAs2InboundSecurity(String flowId, Map.Entry<String, String> entry) throws Exception {

        Document doc = parseXml(entry.getValue());
        Element templatedRoute = findTemplatedRoute(doc);
        if (templatedRoute == null) {
            return;
        }

        Map<String, Element> paramElements = collectParameterElements(templatedRoute);
        // The same bean ids on every load of the flow, so a restart replaces the keys instead of adding them
        String beanSuffix = flowId + "-" + entry.getKey();
        Map<String, String> boundParams = bindAs2SecurityParams(readParameterValues(paramElements), beanSuffix);

        String escapedQuery = buildAs2Query(boundParams).replace("&", "&amp;");

        // ---------- Write back to XML ----------
        if (paramElements.containsKey("uri")) {
            paramElements.get("uri").setAttribute("value", "as2?" + escapedQuery);
        }

        if (paramElements.containsKey("options")) {
            paramElements.get("options").setAttribute("value", escapedQuery);
        }

        // Without it the server cannot sign the MDNs partners ask for
        if (boundParams.containsKey("signingAlgorithm")) {
            setOrCreateParameter(doc, templatedRoute, paramElements, "signingAlgorithm", boundParams.get("signingAlgorithm"));
        }

        for (String sec : AS2_SECURITY_PARAMS) {
            if (paramElements.containsKey(sec)) {
                paramElements.get(sec).setAttribute("value", boundParams.get(sec).replace("&", "&amp;"));
            }
        }

        for (String sensitive : AS2_SENSITIVE_PARAMS) {
            if (paramElements.containsKey(sensitive)) {
                templatedRoute.removeChild(paramElements.get(sensitive));
            }
        }

        entry.setValue(serializeXml(doc));
    }

    private Map<String, String> bindAs2SecurityParams(Map<String, String> allParams, String beanSuffix) throws Exception {

        String password = cleanRaw(allParams.get("password"));
        String alias = cleanRaw(allParams.get("alias"));

        Map<String, String> boundParams = new LinkedHashMap<>();

        for (Map.Entry<String, String> e : allParams.entrySet()) {
            String key = e.getKey();
            if (AS2_SECURITY_PARAMS.contains(key)) {
                String beanId = key + "-" + beanSuffix;
                URI uri = new URI(cleanRaw(e.getValue()));
                context.getRegistry().bind(beanId, loadAs2Key(key, uri, password, alias, boundParams));
                boundParams.put(key, "#" + beanId);
            } else {
                boundParams.put(key, e.getValue());
            }
        }
        return boundParams;
    }

    private static Object loadAs2Key(String key, URI uri, String password, String alias,
                                     Map<String, String> boundParams) throws Exception {
        return switch (key) {
            case "signingCertificateChain" -> {
                Certificate[] chain = AS2KeyProcessor.getSigningCertificateChain(uri, password, alias);
                boundParams.put("signingAlgorithm", AS2KeyProcessor.getSigningAlgorithm(chain));
                yield chain;
            }
            case "signingPrivateKey" -> AS2KeyProcessor.getSigningPrivateKey(uri, password, alias);
            case "decryptingPrivateKey" -> AS2KeyProcessor.getDecryptingPrivateKey(uri, password, alias);
            default -> AS2KeyProcessor.getValidateSigningCertificateChain(uri);
        };
    }

    private static String buildAs2Query(Map<String, String> boundParams) {
        return boundParams.entrySet().stream()
                .filter(e -> !AS2_SENSITIVE_PARAMS.contains(e.getKey()))
                .map(e -> e.getKey() + "=" + e.getValue())
                .collect(Collectors.joining("&"));
    }

    private String cleanRaw(String value) {
        if (value == null) return "";
        if (value.startsWith("RAW(") && value.endsWith(")")) {
            value = value.substring(4, value.length() - 1);
        }
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }

    public void setConnection(TreeMap<String, String> props, String key) throws Exception {
        new Connection(context, props, key).start();
    }

    public void createConnections(TreeMap<String, String> properties) throws Exception {

        for (Map.Entry<String, String> entry : properties.entrySet()) {

            String key = entry.getKey();

            if (key.endsWith("connection.id")) {
                setConnection(properties, key);
            }

        }

    }

    private String setProperty(TreeMap<String, String> properties,String propertyKey, String defaultValue){

        if(properties.containsKey(propertyKey)){
            return properties.get(propertyKey);
        }

        return defaultValue;

    }

    // Add as a nested enum or a separate file
    public enum FlowStatus {
        STARTED("started"),
        STOPPED("stopped"),
        PAUSED("paused"),
        RESUMED("started"),
        RESTARTED("restarted"),
        RESTARTING("restarting"),
        FAILED("failed"),
        UNCONFIGURED("unconfigured"),
        ERROR("error");

        private final String value;

        FlowStatus(String value) { this.value = value; }

        @Override
        public String toString() { return value; }
    }

}
