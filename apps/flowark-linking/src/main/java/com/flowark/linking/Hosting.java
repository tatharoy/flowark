package com.flowark.linking;

import com.flowark.model.enums.HostingKind;
import java.util.List;
import java.util.regex.Pattern;

/**
 * One way a vendor's tool is hosted (SaaS or self-hosted), declared by a dialect file and recognised from the tool's
 * address. The registry picks the dialect file whose hosting matches; a user never names a dialect version.
 *
 * @param id               key within the vendor, for example {@code saas} or {@code managed}
 * @param kind             who runs the tool
 * @param label            what the user sees, for example {@code Dynatrace SaaS}
 * @param note             a caveat shown with the label, or null
 * @param addressPatterns  case-insensitive regular expressions found anywhere in the address; empty for a hosting that
 *                         is only the default
 * @param byDefault        used when no hosting of the vendor matches the address
 */
public record Hosting(String id, HostingKind kind, String label, String note, List<String> addressPatterns,
                      boolean byDefault) {

    public Hosting {
        addressPatterns = List.copyOf(addressPatterns);
    }

    /** True when an address pattern is found in the address (a blank address matches nothing). */
    public boolean matches(String address) {
        if (address == null || address.isBlank()) {
            return false;
        }
        return addressPatterns.stream().anyMatch(p -> Pattern.compile(p, Pattern.CASE_INSENSITIVE).matcher(address).find());
    }
}
