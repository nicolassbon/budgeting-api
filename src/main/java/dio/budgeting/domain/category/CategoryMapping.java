package dio.budgeting.domain.category;

import dio.budgeting.domain.Category;

import java.util.Map;

public final class CategoryMapping {

    private static final Map<Category, String> ENUM_TO_ID = Map.ofEntries(
            Map.entry(Category.COMIDA, "comida"),
            Map.entry(Category.SUPERMERCADO, "supermercado"),
            Map.entry(Category.FARMACIA, "farmacia"),
            Map.entry(Category.ROPA, "ropa"),
            Map.entry(Category.TRANSPORTE, "transporte"),
            Map.entry(Category.VIVIENDA, "vivienda"),
            Map.entry(Category.HOGAR, "hogar"),
            Map.entry(Category.SERVICIOS, "servicios"),
            Map.entry(Category.ENTRETENIMIENTO, "entretenimiento"),
            Map.entry(Category.EDUCACION, "educacion"),
            Map.entry(Category.SALUD, "salud"),
            Map.entry(Category.CUIDADO_PERSONAL, "cuidado-personal"),
            Map.entry(Category.MASCOTAS, "mascotas"),
            Map.entry(Category.SUSCRIPCIONES, "suscripciones"),
            Map.entry(Category.REGALOS, "regalos"),
            Map.entry(Category.IMPUESTOS, "impuestos"),
            Map.entry(Category.DEUDAS, "deudas"),
            Map.entry(Category.OTROS, "otros")
    );

    private static final Map<String, Category> ID_TO_ENUM = Map.ofEntries(
            Map.entry("comida", Category.COMIDA),
            Map.entry("supermercado", Category.SUPERMERCADO),
            Map.entry("farmacia", Category.FARMACIA),
            Map.entry("ropa", Category.ROPA),
            Map.entry("transporte", Category.TRANSPORTE),
            Map.entry("vivienda", Category.VIVIENDA),
            Map.entry("hogar", Category.HOGAR),
            Map.entry("servicios", Category.SERVICIOS),
            Map.entry("entretenimiento", Category.ENTRETENIMIENTO),
            Map.entry("educacion", Category.EDUCACION),
            Map.entry("salud", Category.SALUD),
            Map.entry("cuidado-personal", Category.CUIDADO_PERSONAL),
            Map.entry("mascotas", Category.MASCOTAS),
            Map.entry("suscripciones", Category.SUSCRIPCIONES),
            Map.entry("regalos", Category.REGALOS),
            Map.entry("impuestos", Category.IMPUESTOS),
            Map.entry("deudas", Category.DEUDAS),
            Map.entry("otros", Category.OTROS)
    );

    private CategoryMapping() {
    }

    public static String toCategoryId(Category category) {
        if (category == null) {
            return "otros";
        }
        return ENUM_TO_ID.getOrDefault(category, "otros");
    }

    public static Category toWebCategory(String categoryId) {
        if (categoryId == null) {
            return Category.OTROS;
        }
        return ID_TO_ENUM.getOrDefault(categoryId, Category.OTROS);
    }
}
