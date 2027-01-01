export interface ItemRef {

    /**
     * Unique item identifier
     */
    itemId: string;

    /**
     * Texture path for the item (e.g., 'items/sword.png')
     * This is the only required field.
     */
    texture: string;

    /**
     * Optional display name for the item
     */
    name: string;

    /**
     * How many pieces of a stack (like 'potion' or 'arrow') there are, always 1 for a unique item.
     * Of the template of a unique item (like 'sword' or 'wand') it is how many can be taken out.
     */
    amount: number; //javaType: int
}
