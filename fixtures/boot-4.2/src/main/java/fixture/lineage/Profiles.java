package fixture.lineage;

import java.math.BigDecimal;

/**
 * Mapping target: a callee fills an object its caller built. The caller must see what the callee wrote, through a
 * static helper and through a mapper interface whose implementation does the writing.
 */
public class Profiles {
    private final ProfileMapper mapper;

    public Profiles(ProfileMapper mapper) {
        this.mapper = mapper;
    }

    public ProfileView filled(EmployeeDto dto) {
        ProfileView view = new ProfileView();
        ProfileFiller.fill(view, dto);
        return view;
    }

    public ProfileView mapped(EmployeeDto dto) {
        ProfileView view = new ProfileView();
        mapper.update(dto, view);
        return view;
    }
}

record EmployeeDto(long id, String name, BigDecimal salary) {
}

class ProfileView {
    private String name;
    private BigDecimal salary;

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public BigDecimal getSalary() {
        return salary;
    }

    public void setSalary(BigDecimal salary) {
        this.salary = salary;
    }
}

final class ProfileFiller {
    private ProfileFiller() {
    }

    static void fill(ProfileView view, EmployeeDto employee) {
        view.setName(employee.name());
        view.setSalary(employee.salary());
    }
}

interface ProfileMapper {
    void update(EmployeeDto source, ProfileView target);
}

/** What MapStruct would generate for an {@code @MappingTarget} method. */
class ProfileMapperImpl implements ProfileMapper {
    @Override
    public void update(EmployeeDto source, ProfileView target) {
        target.setName(source.name());
        target.setSalary(source.salary());
    }
}
