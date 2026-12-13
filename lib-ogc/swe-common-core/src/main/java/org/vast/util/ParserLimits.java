/***************************** BEGIN LICENSE BLOCK ***************************

The contents of this file are subject to the Mozilla Public License, v. 2.0.
If a copy of the MPL was not distributed with this file, You can obtain one
at http://mozilla.org/MPL/2.0/.

Software distributed under the License is distributed on an "AS IS" basis,
WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License
for the specific language governing rights and limitations under the License.

******************************* END LICENSE BLOCK ***************************/

package org.vast.util;

/**
 * Configurable upper bounds for SWE, GML, JSON, and binary data parsers and
 * array allocations. Defaults are generous so normal sensor telemetry,
 * spectra, video frames, and bulk payloads operate without interruption while
 * preventing integer overflow or unbounded memory growth on malformed inputs.
 */
public final class ParserLimits
{
    public static final int DEFAULT_MAX_ARRAY_ATOMS = 10_000_000;
    public static final int DEFAULT_MAX_COLLECTION_ELEMENTS = 1_000_000;
    public static final int DEFAULT_MAX_STRING_LENGTH = 16 * 1024 * 1024;
    public static final int DEFAULT_MAX_BINARY_BLOCK_BYTES = 64 * 1024 * 1024;
    public static final int DEFAULT_MAX_BUFFERED_JSON_MEMBERS = 100_000;
    public static final int DEFAULT_MAX_JSON_ATTRIBUTES = 10_000;
    public static final int DEFAULT_MAX_CHOICE_TOKEN_LENGTH = 4_096;
    public static final int DEFAULT_MAX_GEOMETRY_NESTING_DEPTH = 16;

    public static final String PROP_MAX_ARRAY_ATOMS = "org.vast.swe.maxArrayAtoms";
    public static final String PROP_MAX_COLLECTION_ELEMENTS = "org.vast.swe.maxCollectionElements";
    public static final String PROP_MAX_STRING_LENGTH = "org.vast.swe.maxStringLength";
    public static final String PROP_MAX_BINARY_BLOCK_BYTES = "org.vast.swe.maxBinaryBlockBytes";
    public static final String PROP_MAX_BUFFERED_JSON_MEMBERS = "org.vast.swe.maxBufferedJsonMembers";
    public static final String PROP_MAX_JSON_ATTRIBUTES = "org.vast.swe.maxJsonAttributes";
    public static final String PROP_MAX_CHOICE_TOKEN_LENGTH = "org.vast.swe.maxChoiceTokenLength";

    private ParserLimits()
    {
    }

    public static int maxArrayAtoms()
    {
        return readPositiveInt(PROP_MAX_ARRAY_ATOMS, DEFAULT_MAX_ARRAY_ATOMS);
    }

    public static int maxCollectionElements()
    {
        return readPositiveInt(PROP_MAX_COLLECTION_ELEMENTS, DEFAULT_MAX_COLLECTION_ELEMENTS);
    }

    public static int maxStringLength()
    {
        return readPositiveInt(PROP_MAX_STRING_LENGTH, DEFAULT_MAX_STRING_LENGTH);
    }

    public static int maxBinaryBlockBytes()
    {
        return readPositiveInt(PROP_MAX_BINARY_BLOCK_BYTES, DEFAULT_MAX_BINARY_BLOCK_BYTES);
    }

    public static int maxBufferedJsonMembers()
    {
        return readPositiveInt(PROP_MAX_BUFFERED_JSON_MEMBERS, DEFAULT_MAX_BUFFERED_JSON_MEMBERS);
    }

    public static int maxJsonAttributes()
    {
        return readPositiveInt(PROP_MAX_JSON_ATTRIBUTES, DEFAULT_MAX_JSON_ATTRIBUTES);
    }

    public static int maxChoiceTokenLength()
    {
        return readPositiveInt(PROP_MAX_CHOICE_TOKEN_LENGTH, DEFAULT_MAX_CHOICE_TOKEN_LENGTH);
    }

    /**
     * Multiplies {@code elementAtomCount} and {@code arraySize} with overflow
     * detection and checks the result against {@link #maxArrayAtoms()}.
     *
     * @return validated total atom count
     * @throws IllegalArgumentException if either operand is negative, overflows
     *         32-bit integer arithmetic, or exceeds the configured limit
     */
    public static int checkArrayAllocation(int elementAtomCount, int arraySize)
    {
        if (elementAtomCount < 0)
            throw new IllegalArgumentException("Invalid element atom count: " + elementAtomCount);
        if (arraySize < 0)
            throw new IllegalArgumentException("Invalid array size: " + arraySize);
        long total = (long) elementAtomCount * (long) arraySize;
        int limit = maxArrayAtoms();
        if (total > limit)
            throw new IllegalArgumentException(
                "Requested array atom allocation (" + total + ") exceeds maximum allowed (" + limit + ")");
        return (int) total;
    }

    public static int checkCollectionSize(int size, String context)
    {
        int limit = maxCollectionElements();
        if (size < 0 || size > limit)
            throw new IllegalArgumentException(
                context + " size (" + size + ") exceeds maximum allowed (" + limit + ")");
        return size;
    }

    private static int readPositiveInt(String prop, int defaultValue)
    {
        String raw = System.getProperty(prop);
        if (raw == null || raw.isEmpty())
            return defaultValue;
        try
        {
            int parsed = Integer.parseInt(raw.trim());
            return parsed > 0 ? parsed : defaultValue;
        }
        catch (NumberFormatException e)
        {
            return defaultValue;
        }
    }
}
