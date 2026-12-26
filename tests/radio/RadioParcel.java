import android.net.wifi.ScanResult;
import android.os.Parcel;
import android.telephony.CellIdentity;
import android.telephony.CellIdentityLte;
import android.telephony.CellIdentityNr;
import android.telephony.CellInfo;
import android.telephony.CellInfoLte;
import android.telephony.CellInfoNr;
import android.telephony.NetworkRegistrationInfo;
import android.telephony.ServiceState;
import java.util.List;

/** Runs against the debug APK on Android 13+ without installing it or changing any radio settings. */
public final class RadioParcel {
    private static final String CONFIG =
        "{\"wifiScan\":[{\"ssid\":\"Lab\",\"bssid\":\"02:33:44:55:66:77\",\"frequency\":5180,"
        + "\"radio\":{\"capabilities\":\"[RSN-SAE-CCMP][ESS]\",\"width\":2,\"center0\":5210,"
        + "\"standard\":6,\"responder80211mc\":true}}],\"cells\":["
        + "{\"type\":\"LTE\",\"mcc\":\"460\",\"mnc\":\"11\",\"cid\":321,\"area\":75,\"pci\":82,\"channel\":38400,\"bandwidthKhz\":20000},"
        + "{\"type\":\"NR\",\"mcc\":\"460\",\"mnc\":\"11\",\"cid\":5000000000,\"area\":83,\"pci\":123,\"channel\":640000,\"registered\":false}]}";

    public static void main(String[] args) throws Exception {
        // app_process reports uncaught exceptions only to logcat. Preserve failures in CI output.
        try {
            checkRadio();
        } catch (Throwable failure) {
            failure.printStackTrace(System.err);
            System.exit(1);
        }
    }

    private static void checkRadio() throws Exception {
        Class<?> cfg = Class.forName("app.geoshift.core.SimConfig");
        Class<?> fakes = Class.forName("app.geoshift.xposed.Fakes");
        Object codec = cfg.getField("Companion").get(null);
        Object fake = fakes.getField("INSTANCE").get(null);
        Object config = codec.getClass().getMethod("decode", String.class).invoke(codec, CONFIG);

        List<?> results = (List<?>) fakes.getMethod("scanResults", cfg).invoke(fake, config);
        Parcel parcel = Parcel.obtain();
        try {
            ((ScanResult) results.get(0)).writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            ScanResult row = ScanResult.CREATOR.createFromParcel(parcel);
            if (!row.getInformationElements().isEmpty() || row.channelWidth != 2 || row.centerFreq0 != 5210
                    || row.getWifiStandard() != 6 || !row.capabilities.contains("SAE")
                    || !row.is80211mcResponder() || row.getWifiSsid() == null) {
                throw new AssertionError("Unexpected scan result: " + row);
            }
        } finally {
            parcel.recycle();
        }

        Object hidden = codec.getClass().getMethod("decode", String.class).invoke(codec,
            CONFIG.replace("Lab", "").replace("\"standard\":6", "\"standard\":6,\"neighborReport\":true,\"bssTransition\":true"));
        ScanResult hiddenAp = (ScanResult) ((List<?>) fakes.getMethod("scanResults", cfg).invoke(fake, hidden)).get(0);
        Parcel wifiParcel = Parcel.obtain();
        try {
            hiddenAp.writeToParcel(wifiParcel, 0);
            wifiParcel.setDataPosition(0);
            ScanResult row = ScanResult.CREATOR.createFromParcel(wifiParcel);
            List<ScanResult.InformationElement> ies = row.getInformationElements();
            if (row.getWifiSsid() == null || row.getWifiSsid().getBytes().length != 0
                    || ies.size() != 2 || ies.get(0).getId() != 70 || ies.get(0).getBytes().get(0) != 2
                    || ies.get(1).getId() != 127 || ies.get(1).getBytes().get(2) != 8) {
                throw new AssertionError("Hidden SSID or 802.11k/v lost: " + row);
            }
        } finally {
            wifiParcel.recycle();
        }

        java.lang.reflect.Method location = fakes.getMethod("cellLocationResult", cfg, Class.class);
        java.lang.reflect.Method decode = codec.getClass().getMethod("decode", String.class);
        for (int[] counts : new int[][] {{0, 0}, {5, 2}, {46, 0}, {46, 16}, {64, 64}}) {
            Object recorded = decode.invoke(codec, "{\"gnssProfile\":{\"visibleSatellites\":" + counts[0]
                + ",\"usedSatellites\":" + counts[1] + "}}");
            android.location.GnssStatus status = (android.location.GnssStatus)
                fakes.getMethod("gnss", cfg).invoke(fake, recorded);
            Parcel sky = Parcel.obtain();
            try {
                status.writeToParcel(sky, 0);
                sky.setDataPosition(0);
                status = android.location.GnssStatus.CREATOR.createFromParcel(sky);
            } finally {
                sky.recycle();
            }
            int used = 0;
            java.util.Set<String> ids = new java.util.HashSet<>();
            for (int i = 0; i < status.getSatelliteCount(); i++) {
                if (status.usedInFix(i)) used++;
                ids.add(status.getConstellationType(i) + "/" + status.getSvid(i));
            }
            android.location.Location gps = (android.location.Location)
                fakes.getMethod("location", cfg, String.class, long.class).invoke(fake, recorded, "gps", 0L);
            if (status.getSatelliteCount() != counts[0] || ids.size() != counts[0] || used != counts[1]
                    || gps.getExtras().getInt("satellites", -1) != used)
                throw new AssertionError("GNSS replay mismatch: " + status.getSatelliteCount() + "/" + used);
            System.out.println("GNSS visible/used " + ids.size() + "/" + used);
        }
        for (String rat : new String[]{"WCDMA", "GSM", "LTE", "NR"}) {
            Object single = decode.invoke(codec, "{\"cells\":[{\"type\":\"" + rat
                + "\",\"cid\":" + (rat.equals("NR") ? "5000000000" : "321")
                + ",\"area\":75,\"pci\":82}]}");
            List<?> list = (List<?>) fakes.getMethod("cellsOrEmpty", cfg).invoke(fake, single);
            if (list.size() != 1 || !list.get(0).getClass().getSimpleName().equalsIgnoreCase("CellInfo" + rat))
                throw new AssertionError("Extra or wrong RAT: " + list);
            android.os.Bundle legacy = (android.os.Bundle) location.invoke(fake, single, android.os.Bundle.class);
            android.telephony.gsm.GsmCellLocation gsm = (android.telephony.gsm.GsmCellLocation)
                location.invoke(fake, single, android.telephony.CellLocation.class);
            android.telephony.CellIdentity binder = (android.telephony.CellIdentity)
                location.invoke(fake, single, android.telephony.CellIdentity.class);
            Object converted = binder.getClass().getMethod("asCellLocation").invoke(binder);
            if (!gsm.equals(converted)) throw new AssertionError(rat + " Binder mismatch: " + converted + " " + gsm);
            if (legacy.getInt("lac", -1) != 75 || legacy.getInt("cid", -2) != (rat.equals("NR") ? -1 : 321)
                    || !legacy.containsKey("psc") || legacy.getInt("psc") != gsm.getPsc()
                    || (rat.equals("WCDMA") && gsm.getPsc() != 82)) {
                throw new AssertionError(rat + " legacy location: " + legacy + " " + gsm);
            }
            System.out.println(rat + " legacy LAC/CID/PSC " + gsm);
        }
        Object dual = decode.invoke(codec, "{\"cells\":["
            + "{\"type\":\"NR\",\"mcc\":\"460\",\"mnc\":\"11\",\"cid\":5000000000,\"area\":83},"
            + "{\"type\":\"LTE\",\"mcc\":\"460\",\"mnc\":\"11\",\"cid\":321,\"area\":75}]}");
        android.os.Bundle anchor = (android.os.Bundle) location.invoke(fake, dual, android.os.Bundle.class);
        if (anchor.getInt("cid", -1) != 321 || anchor.getInt("lac", -1) != 75
                || ((List<?>) fakes.getMethod("cellsOrEmpty", cfg).invoke(fake, dual)).size() != 2)
            throw new AssertionError("Wrong legacy anchor: " + anchor);
        for (String empty : new String[]{"{}", "{\"cells\":[{\"type\":\"NR\",\"registered\":false}]}"}) {
            Object noServing = decode.invoke(codec, empty);
            if (location.invoke(fake, noServing, android.telephony.CellIdentity.class) != null
                    || !((android.os.Bundle) location.invoke(fake, noServing, android.os.Bundle.class)).isEmpty())
                throw new AssertionError("Unexpected fallback cell");
        }

        List<?> cells = (List<?>) fakes.getMethod("cellsOrEmpty", cfg).invoke(fake, config);
        CellIdentityLte lte = ((CellInfoLte) cells.get(0)).getCellIdentity();
        CellIdentityNr nr = (CellIdentityNr) ((CellInfoNr) cells.get(1)).getCellIdentity();
        if (!"11".equals(lte.getMncString()) || !"11".equals(nr.getMncString())
                || lte.getCi() != 321 || nr.getNci() != 5000000000L) {
            throw new AssertionError("LTE or NR identity changed");
        }

        if (!((CellInfoLte) cells.get(0)).isRegistered() || ((CellInfoNr) cells.get(1)).isRegistered()
                || lte.getEarfcn() != 38400 || lte.getBandwidth() != 20000
                || !java.util.Arrays.equals(lte.getBands(), new int[] {39}) || nr.getNrarfcn() != 640000) {
            throw new AssertionError("Serving/neighbor radio mismatch: " + cells);
        }

        ServiceState state = new ServiceState();
        ServiceState.class.getMethod("setOperatorName", String.class, String.class, String.class)
            .invoke(state, "China Unicom", "Unicom", "46001");
        ServiceState copy = (ServiceState) fakes.getMethod("serviceState", Object.class, cfg)
            .invoke(fake, state, config);
        if (!"46011".equals(copy.getOperatorNumeric()) || !"中国电信".equals(copy.getOperatorAlphaLong())
                || !"46001".equals(state.getOperatorNumeric())) {
            throw new AssertionError("Inconsistent operator: " + copy.getOperatorNumeric()
                + " " + copy.getOperatorAlphaLong());
        }
        if (copy.getChannelNumber() != 38400 || copy.getDuplexMode() != ServiceState.DUPLEX_MODE_UNKNOWN
                || !java.util.Arrays.equals(copy.getCellBandwidths(), new int[] {20000})) {
            throw new AssertionError("Serving radio mismatch: " + copy);
        }
        // Duplex is derived only for a registered LTE data network, never from an empty state.
        Class<?> builderClass = Class.forName("android.telephony.NetworkRegistrationInfo$Builder");
        Object builder = builderClass.getConstructor().newInstance();
        builderClass.getMethod("setDomain", int.class).invoke(builder, 2); // DOMAIN_PS
        builderClass.getMethod("setTransportType", int.class).invoke(builder, 1); // WWAN
        builderClass.getMethod("setRegistrationState", int.class).invoke(builder, 1); // HOME
        builderClass.getMethod("setAccessNetworkTechnology", int.class).invoke(builder, 13); // LTE
        builderClass.getMethod("setCellIdentity", android.telephony.CellIdentity.class).invoke(builder, lte);
        Object registration = builderClass.getMethod("build").invoke(builder);
        ServiceState.class.getMethod("addNetworkRegistrationInfo", registration.getClass())
            .invoke(state, registration);
        ServiceState attached = (ServiceState) fakes.getMethod("serviceState", Object.class, cfg)
            .invoke(fake, state, config);
        if (attached.getChannelNumber() != 38400 || attached.getDuplexMode() != ServiceState.DUPLEX_MODE_TDD
                || !java.util.Arrays.equals(attached.getCellBandwidths(), new int[] {20000})) {
            throw new AssertionError("Registered LTE radio mismatch: " + attached);
        }
        // A location-redacted WWAN registration can still report the original radio technology.
        builderClass.getMethod("setCellIdentity", android.telephony.CellIdentity.class).invoke(builder, (Object) null);
        ServiceState redacted = new ServiceState();
        ServiceState.class.getMethod("addNetworkRegistrationInfo", registration.getClass())
            .invoke(redacted, builderClass.getMethod("build").invoke(builder));
        Object wcdma = decode.invoke(codec, "{\"cells\":[{\"type\":\"WCDMA\",\"area\":75,\"cid\":321,\"pci\":82}]}");
        ServiceState aligned = (ServiceState) fakes.getMethod("serviceState", Object.class, cfg)
            .invoke(fake, redacted, wcdma);
        java.lang.reflect.Method getReg = ServiceState.class.getMethod("getNetworkRegistrationInfo", int.class, int.class);
        Object neighbors = decode.invoke(codec, "{\"cells\":[{\"type\":\"NR\",\"mcc\":\"460\",\"mnc\":\"15\","
            + "\"cid\":456,\"area\":75,\"registered\":false}]}");
        List<?> nearby = (List<?>) fakes.getMethod("cellsOrEmpty", cfg).invoke(fake, neighbors);
        if (nearby.size() != 1 || ((CellInfo) nearby.get(0)).isRegistered()
                || location.invoke(fake, neighbors, CellIdentity.class) != null)
            throw new AssertionError("Neighbor promoted to serving cell");
        for (ServiceState original : new ServiceState[]{state, redacted}) {
            NetworkRegistrationInfo before = (NetworkRegistrationInfo) getReg.invoke(original, 2, 1);
            ServiceState sanitized = (ServiceState) fakes.getMethod("serviceState", Object.class, cfg)
                .invoke(fake, original, neighbors);
            NetworkRegistrationInfo after = (NetworkRegistrationInfo) getReg.invoke(sanitized, 2, 1);
            if (after.getCellIdentity() != null || before.getAccessNetworkTechnology() != after.getAccessNetworkTechnology()
                    || !java.util.Objects.equals(before.getRegisteredPlmn(), after.getRegisteredPlmn())
                    || !java.util.Objects.equals(original.getOperatorNumeric(), sanitized.getOperatorNumeric()))
                throw new AssertionError("Neighbor changed registration or exposed cell identity: " + after);
        }
        System.out.println("Neighbor-only scan preserved network state and removed serving identity");
        Object result = getReg.invoke(aligned, 2, 1);
        if (!Integer.valueOf(3).equals(result.getClass().getMethod("getAccessNetworkTechnology").invoke(result))
                || result.getClass().getMethod("getCellIdentity").invoke(result) != null)
            throw new AssertionError("Redacted WWAN still reports LTE or gained identity: " + result);
        ServiceState visible = (ServiceState) fakes.getMethod("serviceState", Object.class, cfg)
            .invoke(fake, state, wcdma);
        Object visibleReg = getReg.invoke(visible, 2, 1);
        Object identity = visibleReg.getClass().getMethod("getCellIdentity").invoke(visibleReg);
        if (!Integer.valueOf(3).equals(visibleReg.getClass().getMethod("getAccessNetworkTechnology").invoke(visibleReg))
                || !(identity instanceof android.telephony.CellIdentityWcdma)
                || !identity.equals(location.invoke(fake, wcdma, android.telephony.CellIdentity.class)))
            throw new AssertionError("WCDMA service and location mismatch: " + visibleReg);
        android.telephony.CellIdentityWcdma w = (android.telephony.CellIdentityWcdma) identity;
        if (w.getLac() != 75 || w.getCid() != 321 || w.getPsc() != 82)
            throw new AssertionError("Lost WCDMA LAC/CID/PSC: " + w);

        // 跨进程传递后，三个入口的小区身份仍应是广播网，注册信息则使用数据卡的注册网。
        for (String rat : new String[]{"NR", "LTE"}) {
            boolean isNr = rat.equals("NR");
            String broadcast = isNr ? "46000" : "46001";
            String network = isNr ? "46015" : "46011";
            Object shared = decode.invoke(codec, "{\"cells\":[{\"type\":\"" + rat
                + "\",\"mcc\":\"460\",\"mnc\":\"" + network.substring(3)
                + "\",\"broadcastPlmn\":\"" + broadcast + "\",\"cid\":4321,\"area\":75}]}");
            CellInfo info = (CellInfo) ((List<?>) fakes.getMethod("cellsOrEmpty", cfg).invoke(fake, shared)).get(0);
            ServiceState service = (ServiceState) fakes.getMethod("serviceState", Object.class, cfg)
                .invoke(fake, state, shared);
            Parcel wire = Parcel.obtain();
            try {
                info.writeToParcel(wire, 0);
                service.writeToParcel(wire, 0);
                wire.setDataPosition(0);
                info = CellInfo.CREATOR.createFromParcel(wire);
                service = ServiceState.CREATOR.createFromParcel(wire);
            } finally {
                wire.recycle();
            }
            CellIdentity cell = info.getCellIdentity();
            String plmn = isNr ? ((CellIdentityNr) cell).getMccString() + ((CellIdentityNr) cell).getMncString()
                               : ((CellIdentityLte) cell).getMobileNetworkOperator();
            NetworkRegistrationInfo reg = (NetworkRegistrationInfo) getReg.invoke(service, 2, 1);
            if (!broadcast.equals(plmn) || !(isNr ? "中国移动" : "中国联通").equals(cell.getOperatorAlphaLong())
                    || !cell.equals(location.invoke(fake, shared, CellIdentity.class))
                    || !cell.equals(reg.getCellIdentity()) || !network.equals(reg.getRegisteredPlmn())
                    || !network.equals(service.getOperatorNumeric())
                    || !(isNr ? "中国广电" : "中国电信").equals(service.getOperatorAlphaLong()))
                throw new AssertionError("Shared PLMN mismatch: " + cell + " / " + reg + " / " + service.getOperatorNumeric());
            System.out.println(rat + " broadcast " + plmn + ", registration " + reg.getRegisteredPlmn());
        }

        List<?> pair = (List<?>) fakes.getMethod("cellsOrEmpty", cfg).invoke(fake, dual);
        if (!(pair.get(0) instanceof CellInfoLte) || !(pair.get(1) instanceof CellInfoNr)
                || ((CellInfoLte) pair.get(0)).getCellConnectionStatus() != 1
                || ((CellInfoNr) pair.get(1)).getCellConnectionStatus() != 2
                || !((CellInfoLte) pair.get(0)).getCellIdentity().equals(location.invoke(fake, dual, android.telephony.CellIdentity.class)))
            throw new AssertionError("Inconsistent NSA primary/secondary: " + pair);
        Object sharedNsa = decode.invoke(codec, "{\"cells\":["
            + "{\"type\":\"NR\",\"mcc\":\"460\",\"mnc\":\"15\",\"broadcastPlmn\":\"46000\",\"cid\":456,\"area\":83},"
            + "{\"type\":\"LTE\",\"mcc\":\"460\",\"mnc\":\"15\",\"cid\":321,\"area\":75}]}");
        List<?> sharedCells = (List<?>) fakes.getMethod("cellsOrEmpty", cfg).invoke(fake, sharedNsa);
        CellIdentityLte sharedAnchor = ((CellInfoLte) sharedCells.get(0)).getCellIdentity();
        CellIdentityNr sharedNr = (CellIdentityNr) ((CellInfoNr) sharedCells.get(1)).getCellIdentity();
        ServiceState nsaState = (ServiceState) fakes.getMethod("serviceState", Object.class, cfg).invoke(fake, state, sharedNsa);
        NetworkRegistrationInfo nsaReg = (NetworkRegistrationInfo) getReg.invoke(nsaState, 2, 1);
        if (!"46015".equals(sharedAnchor.getMobileNetworkOperator()) || !"00".equals(sharedNr.getMncString())
                || !"46015".equals(nsaReg.getRegisteredPlmn()) || !sharedAnchor.equals(nsaReg.getCellIdentity())
                || !sharedAnchor.equals(location.invoke(fake, sharedNsa, CellIdentity.class)))
            throw new AssertionError("Wrong shared NSA anchor: " + nsaReg);
        System.out.println("Shared NSA primary LTE 46015, secondary NR 46000, registration 46015");
        System.out.println("PASS: Wi-Fi parcel, LTE serving band/width, NR neighbor, operator, duplex, legacy location, WWAN and NSA roles");
    }
}
