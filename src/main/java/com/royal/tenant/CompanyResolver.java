package com.royal.tenant;

import com.royal.common.Errors;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Picks the company for requests that arrive before anyone is signed in (sign-in, sign-up). */
@Component
public class CompanyResolver {
    private final Organizations organizations;

    public CompanyResolver(Organizations organizations) {
        this.organizations = organizations;
    }

    /**
     * The company for a company code. With no code, the only company on the server; with several
     * companies a code is required. An unknown or switched-off company gives an empty result, so
     * sign-in can answer exactly as for a wrong password.
     */
    public Optional<Organizations.Company> resolve(String companyCode) {
        if (companyCode == null || companyCode.isBlank()) {
            var only = organizations.onlyCompany();
            if (only.isEmpty()) throw Errors.badRequest("COMPANY_REQUIRED", "Enter your company code");
            return only.filter(Organizations.Company::active);
        }
        return organizations.findBySlug(companyCode).filter(Organizations.Company::active);
    }
}
