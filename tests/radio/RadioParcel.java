import android.net.wifi.ScanResult;
import android.os.Parcel;
import android.telephony.CellIdentityLte;
import android.telephony.CellIdentityNr;
import android.telephony.CellInfoLte;
import android.telephony.CellInfoNr;
import android.telephony.ServiceState;
import java.util.List;

/** Runs against the debug APK on Android 13+ without installing it or changing any radio settings. */
public final class RadioParcel {
    private static final String CONFIG =
        "{\"wifiScan\":[{\"ssid\":\"Lab\",\"bssid\":\"02:33:44:55:66:77\",\"frequency\":5180,"
        + "\"radio\":{\"capabilities\":\"[RSN-SAE-CCMP][ESS]\",\"width\":2,\"center0\":5210,"
        + "\"standard\":6,\"responder80211mc\":true}}],\"cells\":["
        + "{\"type\":\"LTE\",\"mcc\":\"460\",\"mnc\":\"11\",\"cid\":321,\"area\":75,\"pci\":82},"
        + "{\"type\":\"NR\",\"mcc\":\"460\",\"mnc\":\"11\",\"cid\":5000000000,\"area\":83,\"pci\":123}]}";

    public static void main(String[] args) throws Exception {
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

        List<?> cells = (List<?>) fakes.getMethod("cellsOrEmpty", cfg).invoke(fake, config);
        CellIdentityLte lte = ((CellInfoLte) cells.get(0)).getCellIdentity();
        CellIdentityNr nr = (CellIdentityNr) ((CellInfoNr) cells.get(1)).getCellIdentity();
        if (!"11".equals(lte.getMncString()) || !"11".equals(nr.getMncString())
                || lte.getCi() != 321 || nr.getNci() != 5000000000L) {
            throw new AssertionError("LTE or NR identity changed");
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
        System.out.println("PASS: ScanResult parcel, LTE/NR identity and operator");
    }
}
