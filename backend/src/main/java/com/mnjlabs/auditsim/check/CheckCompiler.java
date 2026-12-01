package com.mnjlabs.auditsim.check;

import com.mnjlabs.auditsim.check.CheckDefinition.Condition;
import com.mnjlabs.auditsim.check.CheckDefinition.Operator;
import com.mnjlabs.auditsim.check.CompiledCheck.CompiledCondition;
import com.mnjlabs.auditsim.check.CompiledCheck.NumericCondition;
import com.mnjlabs.auditsim.check.CompiledCheck.ValidAtCondition;
import com.mnjlabs.auditsim.domain.FactType;
import com.mnjlabs.auditsim.exception.InvalidCheckException;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Validates a definition and resolves parameters. A check that would fail at run time fails here, at save time.
 */
@Component
public class CheckCompiler {

    private static final Pattern PLACEHOLDER = Pattern.compile("^\\$\\{([A-Za-z][A-Za-z0-9_]*)}$");

    public CompiledCheck compile(long checkId, String checkKey, int version, CheckDefinition def) {
        List<String> errors = new ArrayList<>();
        List<CompiledCondition> out = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        Map<String, Object> params = def.params() != null ? def.params() : Map.of();

        for (Condition c : def.conditions()) {
            if (!ids.add(c.id())) {
                errors.add("duplicate condition id '" + c.id() + "'");
                continue;
            }
            String raw = resolve(c.value(), params, def.asOf(), c.id(), errors);
            if (raw == null) {
                continue;
            }
            if (c.op() == Operator.VALID_AT) {
                if (c.fact().kind() != FactType.Kind.TEMPORAL) {
                    errors.add(c.id() + ": VALID_AT requires a temporal fact, " + c.fact() + " is " + c.fact().kind());
                    continue;
                }
                try {
                    out.add(new ValidAtCondition(c.id(), c.fact(), LocalDate.parse(raw)));
                } catch (DateTimeParseException e) {
                    errors.add(c.id() + ": '" + raw + "' is not a date (yyyy-MM-dd)");
                }
            } else {
                if (c.fact().kind() != FactType.Kind.NUMERIC) {
                    errors.add(c.id() + ": " + c.op() + " requires a numeric fact, " + c.fact() + " is " + c.fact().kind());
                    continue;
                }
                try {
                    out.add(new NumericCondition(c.id(), c.fact(), c.period(), c.op(), new BigDecimal(raw), c.requireVerified()));
                } catch (NumberFormatException e) {
                    errors.add(c.id() + ": '" + raw + "' is not a number");
                }
            }
        }
        if (!errors.isEmpty()) {
            throw new InvalidCheckException(errors);
        }
        return new CompiledCheck(checkId, checkKey, version, def.name(), def.asOf(), out, def.logic(), def.escalationOrNone());
    }

    private static String resolve(String value, Map<String, Object> params, LocalDate asOf, String condId, List<String> errors) {
        Matcher m = PLACEHOLDER.matcher(value.strip());
        if (!m.matches()) {
            return value.strip();
        }
        String name = m.group(1);
        if ("asOf".equals(name)) {
            return asOf.toString();
        }
        Object v = params.get(name);
        if (v == null) {
            errors.add(condId + ": unknown parameter '" + name + "'");
            return null;
        }
        return v instanceof BigDecimal bd ? bd.toPlainString() : String.valueOf(v);
    }
}
