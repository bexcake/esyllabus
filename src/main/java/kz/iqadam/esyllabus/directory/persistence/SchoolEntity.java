package kz.iqadam.esyllabus.directory.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "schools")
public class SchoolEntity {

    @Id
    @Column(length = 64, nullable = false)
    private String id;

    @Column(length = 64, nullable = false, unique = true)
    private String code;

    @Column(length = 255, nullable = false)
    private String name;

    @Column(length = 255)
    private String nameKk;

    @Column(length = 255)
    private String nameRu;

    @Column(length = 255)
    private String nameEn;

    @Column(length = 128, nullable = false)
    private String directorUsername;

    @Column
    private Long duHeadEmployeeId;

    @Column
    private Long duHeadUserId;

    @Column
    private Boolean active;

    @Column
    private Instant duSyncedAt;

    @Column
    private Instant duDeletedAt;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getNameKk() {
        return nameKk;
    }

    public void setNameKk(String nameKk) {
        this.nameKk = nameKk;
    }

    public String getNameRu() {
        return nameRu;
    }

    public void setNameRu(String nameRu) {
        this.nameRu = nameRu;
    }

    public String getNameEn() {
        return nameEn;
    }

    public void setNameEn(String nameEn) {
        this.nameEn = nameEn;
    }

    public String getDirectorUsername() {
        return directorUsername;
    }

    public void setDirectorUsername(String directorUsername) {
        this.directorUsername = directorUsername;
    }

    public Long getDuHeadEmployeeId() {
        return duHeadEmployeeId;
    }

    public void setDuHeadEmployeeId(Long duHeadEmployeeId) {
        this.duHeadEmployeeId = duHeadEmployeeId;
    }

    public Long getDuHeadUserId() {
        return duHeadUserId;
    }

    public void setDuHeadUserId(Long duHeadUserId) {
        this.duHeadUserId = duHeadUserId;
    }

    public boolean isActive() {
        return !Boolean.FALSE.equals(active) && duDeletedAt == null;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public Instant getDuSyncedAt() {
        return duSyncedAt;
    }

    public void setDuSyncedAt(Instant duSyncedAt) {
        this.duSyncedAt = duSyncedAt;
    }

    public Instant getDuDeletedAt() {
        return duDeletedAt;
    }

    public void setDuDeletedAt(Instant duDeletedAt) {
        this.duDeletedAt = duDeletedAt;
    }
}
