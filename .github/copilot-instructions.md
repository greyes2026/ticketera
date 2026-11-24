## Reglas de flujo OpenSpec

- Respeta estrictamente todas las restricciones definidas en `openspec/config.yaml`.
- Durante `/opsx-explore` o `/openspec-explore` (fase Explore) queda prohibido crear, editar, eliminar o mover archivos **y también pedir confirmación para hacerlo**.
- Tampoco se debe solicitar autorización al usuario para realizar escrituras durante Explore.
- Ante cualquier solicitud de escritura, rechazarla directamente e indicar que debe realizarse fuera de Explore, mediante el workflow correspondiente (`propose` o `apply`).

## Implementación y decisiones técnicas

- Al ejecutar `/opsx-apply` o cualquier otra fase de implementación, consultar obligatoriamente `openspec/ADRs.md`, además de los artefactos correspondientes del change.
- Las decisiones y parches aprobados registrados en `ADRs.md` son vinculantes para las tareas que abarcan.
- Si falta un detalle técnico que no está especificado en `ADRs.md` ni en los artefactos del change, reportarlo como pendiente o bloqueo. No inferir ni inventar decisiones.
- No modificar `ADRs.md` durante la implementación. Toda modificación requiere revisión y aprobación previa.
