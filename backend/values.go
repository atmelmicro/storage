package main

import (
	"regexp"
	"strings"
)

type ParamPair struct {
	Name  string
	Value string
}

var (
	// Capacitance: explicit prefixed units first (pF, nF, uF, µF, μF, mF), then bare F.
	reCapPrefixed = regexp.MustCompile(`(?i)(?:^|[\s,;/(\[\-])(\d+(?:\.\d+)?)\s*(p|n|u|µ|μ|m)f(?:$|[\s,;/)\]+±\-])`)
	reCapBareF    = regexp.MustCompile(`(?:^|[\s,;/(\[])(\d+(?:\.\d+)?)\s*F(?:$|[\s,;/)\]+±\-])`)
	reCapRKM      = regexp.MustCompile(`(?:^|[\s,;/(\[])(\d+)(p|n|u|µ|μ)(\d+)(?:$|[\s,;/)\]+±\-])`)

	// Resistance: explicit Ohm symbol/word first (preserving m vs M case), then RKM / k / M / R shorthand.
	reResOhmWord   = regexp.MustCompile(`(?:^|[\s,;/(\[\-])(\d+(?:\.\d+)?)\s*(m|k|K|M|G)?(?:Ω|Ω|[Oo][Hh][Mm][Ss]?)(?:$|[\s,;/)\]+±\-])`)
	reResMilliR    = regexp.MustCompile(`(?:^|[\s,;/(\[\-])(\d+(?:\.\d+)?)\s*m[Rr](?:$|[\s,;/)\]+±\-])`)
	reResRKM       = regexp.MustCompile(`(?:^|[\s,;/(\[])(\d+)([Rr]|[kK]|M|G)(\d+)(?:$|[\s,;/)\]+±\-])`)
	reResShorthand = regexp.MustCompile(`(?:^|[\s,;/(\[])(\d+(?:\.\d+)?)\s*([Rr]|[kK]|M|G)(?:$|[\s,;/)\]+±\-])`)

	// Inductance: explicit prefixed units first (pH, nH, uH, µH, μH, mH), then bare H, then RKM (e.g. 4u7, 2n2).
	reIndPrefixed = regexp.MustCompile(`(?i)(?:^|[\s,;/(\[\-])(\d+(?:\.\d+)?)\s*(p|n|u|µ|μ|m)h(?:$|[\s,;/)\]+±\-])`)
	reIndBareH    = regexp.MustCompile(`(?:^|[\s,;/(\[])(\d+(?:\.\d+)?)\s*H(?:$|[\s,;/)\]+±\-])`)
	reIndRKM      = regexp.MustCompile(`(?:^|[\s,;/(\[])(\d+)(n|u|µ|μ|m)(\d+)(?:$|[\s,;/)\]+±\-])`)
)

// ExtractComponentValue attempts to determine the primary electrical value
// (capacitance, resistance, or inductance) for passive components.
// For categories where a single R/L/C value does not make sense, it returns "".
func ExtractComponentValue(category, description, mfrPartNumber string, params []ParamPair) string {
	cat := strings.TrimSpace(category)
	if !isPassiveValueCategory(cat) {
		return ""
	}

	if v := extractValueFromParams(cat, params); v != "" {
		return v
	}
	if v := extractValueFromText(cat, description); v != "" {
		return v
	}
	if v := extractExplicitValueFromPartNumber(cat, mfrPartNumber); v != "" {
		return v
	}
	return ""
}

func extractExplicitValueFromPartNumber(category, mfrPartNumber string) string {
	mpn := strings.TrimSpace(mfrPartNumber)
	if mpn == "" {
		return ""
	}
	switch category {
	case "Capacitors":
		if m := reCapPrefixed.FindStringSubmatch(mpn); m != nil {
			return formatNumber(m[1]) + normalizeCapPrefix(m[2]) + "F"
		}
	case "Resistors":
		if m := reResOhmWord.FindStringSubmatch(mpn); m != nil {
			return formatNumber(m[1]) + normalizeResPrefix(m[2]) + "Ω"
		}
		if m := reResMilliR.FindStringSubmatch(mpn); m != nil {
			return formatNumber(m[1]) + "mΩ"
		}
	case "Inductors":
		if m := reIndPrefixed.FindStringSubmatch(mpn); m != nil {
			return formatNumber(m[1]) + normalizeIndPrefix(m[2]) + "H"
		}
	}
	return ""
}

func isPassiveValueCategory(category string) bool {
	switch category {
	case "Capacitors", "Resistors", "Inductors":
		return true
	default:
		return false
	}
}

func extractValueFromParams(category string, params []ParamPair) string {
	for _, p := range params {
		name := strings.ToLower(strings.TrimSpace(p.Name))
		val := strings.TrimSpace(p.Value)
		if name == "" || val == "" || val == "-" {
			continue
		}

		switch category {
		case "Capacitors":
			if name == "capacitance" || name == "kapacita" || strings.HasPrefix(name, "capacitance ") || strings.HasPrefix(name, "capacitance(") {
				if norm := extractCapacitance(val); norm != "" {
					return norm
				}
				return normalizeUnitSpacing(val)
			}
		case "Resistors":
			if strings.Contains(name, "dc resistance") || strings.Contains(name, "dcr") ||
				strings.Contains(name, "esr") || strings.Contains(name, "insulation") ||
				strings.Contains(name, "contact") || strings.Contains(name, "thermal") {
				continue
			}
			if name == "resistance" || name == "odpor" || strings.HasPrefix(name, "resistance ") || strings.HasPrefix(name, "resistance(") {
				if norm := extractResistance(val); norm != "" {
					return norm
				}
				return normalizeUnitSpacing(val)
			}
		case "Inductors":
			if name == "inductance" || name == "indukčnost" || name == "indukcnost" || strings.HasPrefix(name, "inductance ") || strings.HasPrefix(name, "inductance(") {
				if norm := extractInductance(val); norm != "" {
					return norm
				}
				return normalizeUnitSpacing(val)
			}
		}
	}
	return ""
}

func extractValueFromText(category, text string) string {
	text = strings.TrimSpace(text)
	if text == "" {
		return ""
	}
	switch category {
	case "Capacitors":
		return extractCapacitance(text)
	case "Resistors":
		return extractResistance(text)
	case "Inductors":
		return extractInductance(text)
	default:
		return ""
	}
}

func extractCapacitance(text string) string {
	if m := reCapPrefixed.FindStringSubmatch(text); m != nil {
		return formatNumber(m[1]) + normalizeCapPrefix(m[2]) + "F"
	}
	if m := reCapRKM.FindStringSubmatch(text); m != nil {
		return formatNumber(m[1]+"."+m[3]) + normalizeCapPrefix(m[2]) + "F"
	}
	if m := reCapBareF.FindStringSubmatch(text); m != nil {
		return formatNumber(m[1]) + "F"
	}
	return ""
}

func extractResistance(text string) string {
	if m := reResOhmWord.FindStringSubmatch(text); m != nil {
		return formatNumber(m[1]) + normalizeResPrefix(m[2]) + "Ω"
	}
	if m := reResMilliR.FindStringSubmatch(text); m != nil {
		return formatNumber(m[1]) + "mΩ"
	}
	if m := reResRKM.FindStringSubmatch(text); m != nil {
		return formatNumber(m[1]+"."+m[3]) + normalizeResPrefix(m[2]) + "Ω"
	}
	if m := reResShorthand.FindStringSubmatch(text); m != nil {
		return formatNumber(m[1]) + normalizeResPrefix(m[2]) + "Ω"
	}
	return ""
}

func extractInductance(text string) string {
	if m := reIndPrefixed.FindStringSubmatch(text); m != nil {
		return formatNumber(m[1]) + normalizeIndPrefix(m[2]) + "H"
	}
	if m := reIndRKM.FindStringSubmatch(text); m != nil {
		return formatNumber(m[1]+"."+m[3]) + normalizeIndPrefix(m[2]) + "H"
	}
	if m := reIndBareH.FindStringSubmatch(text); m != nil {
		return formatNumber(m[1]) + "H"
	}
	return ""
}

func normalizeCapPrefix(p string) string {
	switch strings.ToLower(p) {
	case "p":
		return "p"
	case "n":
		return "n"
	case "u", "µ", "μ":
		return "u"
	case "m":
		return "m"
	default:
		return ""
	}
}

func normalizeResPrefix(p string) string {
	switch p {
	case "m":
		return "m"
	case "k", "K":
		return "k"
	case "M":
		return "M"
	case "G", "g":
		return "G"
	case "R", "r", "":
		return ""
	default:
		return ""
	}
}

func normalizeIndPrefix(p string) string {
	switch strings.ToLower(p) {
	case "p":
		return "p"
	case "n":
		return "n"
	case "u", "µ", "μ":
		return "u"
	case "m":
		return "m"
	default:
		return ""
	}
}

func formatNumber(s string) string {
	s = strings.TrimSpace(s)
	if strings.Contains(s, ".") {
		s = strings.TrimRight(s, "0")
		s = strings.TrimRight(s, ".")
	}
	return s
}

func normalizeUnitSpacing(s string) string {
	s = strings.Join(strings.Fields(s), "")
	s = strings.ReplaceAll(s, "µ", "u")
	s = strings.ReplaceAll(s, "μ", "u")
	s = strings.ReplaceAll(s, "Ω", "Ω")
	return s
}
