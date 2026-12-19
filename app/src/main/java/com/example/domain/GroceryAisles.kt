package com.example.domain

import java.util.Locale

/**
 * Groups shopping-list items by supermarket aisle so a grocery checklist can be walked through
 * the store in one pass. Classification is offline and keyword based: the longest keyword found
 * in the item wins, so "frozen peas" lands in Frozen and "peanut butter" in Pantry, not Dairy.
 */
object GroceryAisles {

    /** Aisles in a typical walking order through a store. */
    enum class Aisle(val label: String) {
        PRODUCE("Produce"),
        BAKERY("Bakery"),
        MEAT_SEAFOOD("Meat & seafood"),
        DAIRY_EGGS("Dairy & eggs"),
        DELI("Deli"),
        PANTRY("Pantry"),
        SPICES_BAKING("Spices & baking"),
        BREAKFAST("Breakfast"),
        SNACKS("Snacks & sweets"),
        BEVERAGES("Drinks"),
        FROZEN("Frozen"),
        HOUSEHOLD("Household"),
        PERSONAL_CARE("Personal care"),
        BABY_PET("Baby & pet"),
        OTHER("Other"),
    }

    private val keywords: Map<Aisle, List<String>> = mapOf(
        Aisle.PRODUCE to listOf(
            "produce", "apple", "banana", "orange", "lemon", "lime", "grape", "berry", "berries",
            "strawberr", "blueberr", "raspberr", "melon", "watermelon", "pear", "peach", "plum",
            "mango", "pineapple", "kiwi", "avocado", "tomato", "potato", "sweet potato", "onion",
            "garlic", "ginger", "carrot", "celery", "cucumber", "lettuce", "spinach", "kale",
            "greens", "salad", "arugula", "broccoli", "cauliflower", "cabbage", "pepper",
            "zucchini", "squash", "mushroom", "herbs", "cilantro", "parsley", "basil", "mint",
            "scallion", "leek", "eggplant", "aubergine", "corn", "beans green", "green beans", "asparagus", "fruit", "veg",
        ),
        Aisle.BAKERY to listOf(
            "bread", "sourdough", "baguette", "bagel", "croissant", "bun", "buns", "roll", "rolls",
            "muffin", "tortilla", "pita", "naan", "cake", "pastry", "donut", "doughnut", "loaf",
        ),
        Aisle.MEAT_SEAFOOD to listOf(
            "chicken", "beef", "steak", "pork", "bacon", "sausage", "ham", "lamb", "turkey",
            "mince", "ground beef", "fish", "salmon", "tuna steak", "cod", "shrimp", "prawn",
            "seafood", "meat", "tofu", "tempeh",
        ),
        Aisle.DAIRY_EGGS to listOf(
            "milk", "oat milk", "almond milk", "soy milk", "cream", "sour cream", "butter",
            "cheese", "cheddar", "mozzarella", "parmesan", "feta", "yogurt", "yoghurt", "egg",
            "eggs", "kefir", "creamer",
        ),
        Aisle.DELI to listOf("deli", "salami", "prosciutto", "hummus", "olives", "dip", "rotisserie"),
        Aisle.PANTRY to listOf(
            "pantry", "rice", "pasta", "spaghetti", "noodle", "flour tortilla", "quinoa", "oats",
            "lentil", "chickpea", "beans", "canned", "tin", "soup", "stock", "broth", "sauce",
            "tomato sauce", "passata", "ketchup", "mustard", "mayo", "mayonnaise", "vinegar",
            "olive oil", "oil", "peanut butter", "jam", "honey", "syrup", "nuts", "tuna", "soy sauce",
        ),
        Aisle.SPICES_BAKING to listOf(
            "salt", "black pepper", "spice", "cumin", "paprika", "cinnamon", "oregano", "flour",
            "sugar", "baking", "baking soda", "baking powder", "yeast", "vanilla", "cocoa",
        ),
        Aisle.BREAKFAST to listOf("cereal", "granola", "muesli", "porridge", "pancake"),
        Aisle.SNACKS to listOf(
            "snack", "chips", "crisps", "crackers", "popcorn", "chocolate", "candy", "cookies",
            "biscuits", "pretzel", "bar", "bars",
        ),
        Aisle.BEVERAGES to listOf(
            "coffee", "coffee beans", "tea", "juice", "soda", "water", "sparkling", "beer", "wine",
            "kombucha", "drink", "drinks",
        ),
        Aisle.FROZEN to listOf("frozen", "ice cream", "ice", "pizza", "fries", "peas"),
        Aisle.HOUSEHOLD to listOf(
            "paper towel", "toilet paper", "toilet roll", "kitchen roll", "tissues", "detergent", "laundry", "dish soap",
            "dishwasher", "sponge", "trash bag", "bin bag", "foil", "cling", "batteries",
            "light bulb", "cleaner", "bleach",
        ),
        Aisle.PERSONAL_CARE to listOf(
            "shampoo", "conditioner", "soap", "toothpaste", "toothbrush", "floss", "deodorant",
            "razor", "lotion", "sunscreen", "medication", "medicine", "vitamins", "toiletries",
            "plasters", "band-aid",
        ),
        Aisle.BABY_PET to listOf("diaper", "nappies", "nappy", "wipes", "formula", "baby", "dog", "cat", "pet", "litter"),
    )

    // Pre-sorted longest keyword first so the most specific phrase wins.
    private val index: List<Pair<String, Aisle>> = keywords
        .flatMap { (aisle, words) -> words.map { it to aisle } }
        .sortedByDescending { it.first.length }

    fun classify(itemText: String): Aisle {
        val normalized = " " + itemText.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9\\- ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim() + " "
        for ((keyword, aisle) in index) {
            // Match at a word start so "ham" doesn't match "shampoo"; allow simple plural/suffix.
            if (normalized.contains(" $keyword")) return aisle
        }
        return Aisle.OTHER
    }

    /**
     * Stable sort of items by aisle order. Items in the same aisle keep their relative order.
     * When [checkedLast] is true, ticked items go after every unticked item.
     */
    fun <T> sortByAisle(
        items: List<T>,
        text: (T) -> String,
        isChecked: (T) -> Boolean,
        checkedLast: Boolean = true,
    ): List<T> = items.withIndex()
        .sortedWith(
            compareBy<IndexedValue<T>> { if (checkedLast && isChecked(it.value)) 1 else 0 }
                .thenBy { classify(text(it.value)).ordinal }
                .thenBy { it.index }
        )
        .map { it.value }
}
