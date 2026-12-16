package org.assimbly.dil.validation.jsch;

import com.jcraft.jsch.JSch;
import org.assimbly.util.Settings;

public class JschConfig {

    private static final String SERVER_HOST_KEY = "server_host_key";
    private static final String PUBKEY_ACCEPTED_ALGORITHMS = "PubkeyAcceptedAlgorithms";
    private static final String KEX = "kex";

    public static void enableExtraConfigOnJsch() {
        setExtraConfigFromEnvironmentVar(SERVER_HOST_KEY, Settings.JSCH_SERVER_HOST_KEY);
        setExtraConfigFromEnvironmentVar(PUBKEY_ACCEPTED_ALGORITHMS, Settings.JSCH_PUBKEY_ACCEPTED_ALGORITHMS);
        setExtraConfigFromEnvironmentVar(KEX, Settings.JSCH_KEX);
    }

    private static String[] getExtraConfigFromEnvironmentVar(String envVar) {
        String envVarValue = Settings.get(envVar);
        if(envVarValue!=null && !envVarValue.isEmpty()) {
            return envVarValue.split(",");
        }
        return new String[0];
    }

    private static void setExtraConfigFromEnvironmentVar(String key, String envVar) {
        String[] extraConfArr = getExtraConfigFromEnvironmentVar(envVar);
        for (String extraConf: extraConfArr) {
            setJschConfig(key, extraConf);
        }
    }

    private static void setJschConfig(String key, String additionalKeyValue) {
        String keyValue = JSch.getConfig(key);
        boolean isKeyValueEmpty = keyValue.isEmpty();
        String additionalKeyValueMiddlePos = ","+additionalKeyValue+",";
        String additionalKeyValueEndPos = ","+additionalKeyValue;

        if(isKeyValueEmpty) {
            JSch.setConfig(key, additionalKeyValue);
        } else {
            if(!keyValue.equalsIgnoreCase(additionalKeyValue) && !keyValue.contains(additionalKeyValueMiddlePos) && !keyValue.endsWith(additionalKeyValueEndPos)) {
                JSch.setConfig(key, keyValue + additionalKeyValueEndPos);
            }
        }
    }

}
