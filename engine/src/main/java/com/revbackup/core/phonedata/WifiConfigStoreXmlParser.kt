package com.revbackup.core.phonedata

import com.revbackup.core.model.WifiNetworkEntry
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.util.Locale

object WifiConfigStoreXmlParser {
    private fun eapMethodLabel(raw: String): String = when (raw.trim()) {
        "0" -> "PEAP"
        "1" -> "TLS"
        "2" -> "TTLS"
        "3" -> "PWD"
        "4" -> "SIM"
        "5" -> "AKA"
        "6" -> "AKA'"
        "7" -> "UNAUTH_TLS"
        else -> raw.trim()
    }

    private fun phase2MethodLabel(raw: String): String = when (raw.trim()) {
        "0", "NONE" -> ""
        "1" -> "PAP"
        "2" -> "MSCHAP"
        "3" -> "MSCHAPV2"
        "4" -> "GTC"
        "5" -> "SIM"
        "6" -> "AKA"
        "7" -> "AKA'"
        else -> raw.trim()
    }

    fun parse(xmlText: String): List<WifiNetworkEntry> {
        val list = mutableListOf<WifiNetworkEntry>()
        runCatching {
            val parser = XmlPullParserFactory.newInstance().newPullParser()
            parser.setInput(xmlText.reader())
            var inWifiConfig = false
            var inEnterpriseConfig = false
            var currentAttr = ""
            var ssid = ""
            var psk = ""
            var hidden = false
            var security = "Open"
            var isEnterprise = false
            var eapMethod = ""
            var phase2Method = ""
            var identity = ""
            var domainSuffixMatch = ""
            var caCertAlias = ""

            fun resetFields() {
                currentAttr = ""
                ssid = ""; psk = ""; hidden = false; security = "Open"
                isEnterprise = false; eapMethod = ""; phase2Method = ""
                identity = ""; domainSuffixMatch = ""; caCertAlias = ""
            }

            fun flushEntry() {
                if (ssid.isNotBlank()) {
                    val finalSec = if (isEnterprise) {
                        if (eapMethod.isNotBlank()) "Enterprise ($eapMethod)" else "WPA2/WPA3 Enterprise"
                    } else {
                        security
                    }
                    list.add(
                        WifiNetworkEntry(
                            ssid = ssid,
                            security = finalSec,
                            preSharedKey = psk,
                            hidden = hidden,
                            isEnterprise = isEnterprise,
                            eapMethod = eapMethod,
                            phase2Method = phase2Method,
                            identity = identity,
                            domainSuffixMatch = domainSuffixMatch,
                            caCertAlias = caCertAlias
                        )
                    )
                }
                resetFields()
            }

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        when (parser.name) {
                            "Network" -> {
                                flushEntry()
                                inWifiConfig = false
                                inEnterpriseConfig = false
                            }
                            "WifiConfiguration" -> {
                                if (ssid.isNotBlank()) flushEntry()
                                inWifiConfig = true
                                inEnterpriseConfig = false
                            }
                            "WifiEnterpriseConfiguration" -> {
                                inEnterpriseConfig = true
                                isEnterprise = true
                            }
                            else -> if (inWifiConfig || inEnterpriseConfig) {
                                currentAttr = parser.getAttributeValue(null, "name").orEmpty()
                                val attrVal = parser.getAttributeValue(null, "value").orEmpty()
                                when {
                                    parser.name == "boolean" && currentAttr == "HiddenSSID" -> {
                                        hidden = attrVal == "true"
                                    }
                                    inEnterpriseConfig && parser.name == "int" && currentAttr == "EapMethod" -> {
                                        val lbl = eapMethodLabel(attrVal)
                                        if (lbl.isNotBlank()) eapMethod = lbl
                                    }
                                    inEnterpriseConfig && parser.name == "int" && currentAttr == "Phase2Method" -> {
                                        val lbl = phase2MethodLabel(attrVal)
                                        if (lbl.isNotBlank()) phase2Method = lbl
                                    }
                                    parser.name == "string" && currentAttr == "KeyMgmt" && attrVal.contains("EAP", ignoreCase = true) -> {
                                        isEnterprise = true
                                    }
                                }
                            }
                        }
                    }
                    XmlPullParser.TEXT -> {
                        if (inWifiConfig || inEnterpriseConfig) {
                            val txt = parser.text?.trim().orEmpty()
                            if (txt.isNotBlank()) {
                                when (currentAttr) {
                                    "SSID" -> ssid = txt.trim('"')
                                    "PreSharedKey" -> {
                                        psk = txt.trim('"')
                                        if (!isEnterprise) security = "WPA2/WPA3 PSK"
                                    }
                                    "SAE" -> if (!isEnterprise) security = "WPA3 SAE"
                                    "AllowedKeyMgmt" -> {
                                        val lower = txt.lowercase(Locale.US)
                                        if (lower.contains("eap") || lower.contains("802")) {
                                            isEnterprise = true
                                        }
                                    }
                                    "EapMethod" -> if (inEnterpriseConfig) eapMethod = eapMethodLabel(txt)
                                    "Phase2Method" -> if (inEnterpriseConfig) phase2Method = phase2MethodLabel(txt)
                                    "Identity" -> if (inEnterpriseConfig) identity = txt.trim('"')
                                    "Password" -> if (inEnterpriseConfig && psk.isBlank()) psk = txt.trim('"')
                                    "DomainSuffixMatch", "DomSuffixMatch" -> if (inEnterpriseConfig) domainSuffixMatch = txt.trim('"')
                                    "CaCertificateAlias", "CaCertificateAliases" -> if (inEnterpriseConfig) caCertAlias = txt.trim('"')
                                }
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        when (parser.name) {
                            "WifiEnterpriseConfiguration" -> inEnterpriseConfig = false
                            "WifiConfiguration" -> inWifiConfig = false
                            "Network" -> {
                                inWifiConfig = false
                                inEnterpriseConfig = false
                                flushEntry()
                            }
                            "string", "boolean", "byte-array", "int" -> currentAttr = ""
                        }
                    }
                }
                event = parser.next()
            }
            flushEntry()
        }
        return list.distinctBy { it.ssid }.sortedBy { it.ssid.lowercase(Locale.US) }
    }
}
