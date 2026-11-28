package fixture.methodsecurity.findings;

import org.springframework.stereotype.Service;

/** Implements ArchiveApi: its annotations reach these methods through the interface and its method. */
@Service
public class ArchiveService implements ArchiveApi {
    @Override
    public String purge(String archive) {
        return "purged " + archive;
    }

    @Override
    public String list() {
        return "archives";
    }
}
