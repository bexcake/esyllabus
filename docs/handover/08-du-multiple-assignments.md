# DU employee assignments

## Contract

The current DU response lets one employee have several organization assignments,
but returns one shared `position` and `status` at employee level:

```json
{
  "employeeId": 123,
  "userId": 456,
  "departments": [
    {
      "id": 7,
      "nameKk": "...",
      "nameRu": "...",
      "nameEn": "School of Computing",
      "departmentType": {
        "id": 2,
        "name": "School"
      }
    }
  ],
  "position": {
    "id": 10,
    "nameEn": "Senior Lecturer"
  },
  "status": {
    "id": 1,
    "nameEn": "Working"
  }
}
```

`departmentType.id=1` means a department and `departmentType.id=2` means a school.
This contract cannot represent different positions or employment statuses for the
same employee in two organizations. DU must place `position` and `status` inside
every `departments[]` item if those values may differ by assignment.

## ESyllabus processing

- Every assignment is stored in `staff_assignments` with its own organization, type, position, status, raw JSON, synchronization time, and soft-delete marker.
- With the current contract, shared employee-level `position` and `status` are copied to every assignment.
- If DU later returns assignment-level `position` and `status`, those values take precedence without a database migration.
- Business school membership uses active assignments with `departmentType.id=2`.
- An active librarian assignment is the intentional exception because the university library may be represented as a type `1` organization.
- The profile fields `schoolId`, `schoolName`, `positionTitle`, and `status` contain the primary active assignment for backward compatibility.
- Full active school membership is returned as `schoolAssignments` by `/api/me` and all staff directory/picker endpoints.
- A missing assignment is soft-deleted only after a complete employees snapshot has been received.
- An employee stays active while at least one eligible assignment stays active.
- Legacy responses with top-level `school`, `position`, and `status` remain supported during the DU migration.

## Required stability guarantees from DU

- `employeeId`, `userId`, and organization `id` are stable identifiers.
- `departmentType.id` keeps the documented values `1` and `2`.
- DU confirms whether `position` and `status` are always shared. Otherwise, every assignment must contain its own values.
- A transferred or dismissed assignment either remains with a changed status or disappears from the next complete snapshot.
- Pagination metadata describes the complete employee snapshot.
