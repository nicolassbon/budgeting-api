package dio.budgeting.domain.category;

import java.util.List;

public final class DefaultCategories {

    private record Entry(String id, String name) {
    }

    private static final List<Entry> CONTRACT_CATEGORIES = List.of(
            new Entry("comida", "Comida"),
            new Entry("supermercado", "Supermercado"),
            new Entry("farmacia", "Farmacia"),
            new Entry("ropa", "Ropa"),
            new Entry("transporte", "Transporte"),
            new Entry("vivienda", "Vivienda"),
            new Entry("hogar", "Hogar"),
            new Entry("servicios", "Servicios"),
            new Entry("entretenimiento", "Entretenimiento"),
            new Entry("educacion", "Educación"),
            new Entry("salud", "Salud"),
            new Entry("cuidado-personal", "Cuidado personal"),
            new Entry("mascotas", "Mascotas"),
            new Entry("suscripciones", "Suscripciones"),
            new Entry("regalos", "Regalos"),
            new Entry("impuestos", "Impuestos"),
            new Entry("deudas", "Deudas"),
            new Entry("otros", "Otros")
    );

    private DefaultCategories() {
    }

    public static List<UserCategory> forOwner(Long ownerId) {
        return CONTRACT_CATEGORIES.stream()
                .map(entry -> new UserCategory(ownerId, entry.id(), entry.name(), false, 0L))
                .toList();
    }
}
