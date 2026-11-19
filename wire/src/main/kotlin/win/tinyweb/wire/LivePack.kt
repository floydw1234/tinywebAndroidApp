package win.tinyweb.wire

/**
 * The built-in live-games pack: trivia questions,
 * pictionary words, charades prompts. Generated from
 * live-pack.json (sha256
 * 610be7ef2d233486ee002dc70220811e31e29469ab9ffda6ffb63ff219c5ae2f)
 * — regenerate, never hand-edit. Identical data ships
 * in the iOS app; the pick vectors are pinned in tests
 * on both platforms.
 */
data class TriviaQuestion(val q: String, val choices: List<String>, val answer: Int)

object LivePack {
    val trivia: List<TriviaQuestion> = listOf(
        TriviaQuestion("Which planet is known as the Red Planet?", listOf("Venus", "Mars", "Jupiter", "Mercury"), 1),
        TriviaQuestion("How many sides does a hexagon have?", listOf("Five", "Seven", "Six", "Eight"), 2),
        TriviaQuestion("What is the largest ocean on Earth?", listOf("Atlantic", "Indian", "Arctic", "Pacific"), 3),
        TriviaQuestion("Which animal is called the king of the jungle?", listOf("Tiger", "Lion", "Elephant", "Gorilla"), 1),
        TriviaQuestion("How many minutes are in three hours?", listOf("120", "150", "180", "210"), 2),
        TriviaQuestion("What do bees make?", listOf("Milk", "Silk", "Honey", "Wax candles"), 2),
        TriviaQuestion("Which instrument has 88 keys?", listOf("Guitar", "Piano", "Harp", "Accordion"), 1),
        TriviaQuestion("What is the tallest land animal?", listOf("Horse", "Elephant", "Giraffe", "Camel"), 2),
        TriviaQuestion("In which sport would you use a shuttlecock?", listOf("Tennis", "Badminton", "Squash", "Cricket"), 1),
        TriviaQuestion("What color do you get by mixing blue and yellow paint?", listOf("Purple", "Orange", "Green", "Brown"), 2),
        TriviaQuestion("How many legs does a spider have?", listOf("Six", "Eight", "Ten", "Twelve"), 1),
        TriviaQuestion("Which month has an extra day in a leap year?", listOf("January", "February", "March", "April"), 1),
        TriviaQuestion("What is the main ingredient in guacamole?", listOf("Tomato", "Avocado", "Onion", "Pepper"), 1),
        TriviaQuestion("Which country is home to the kangaroo?", listOf("India", "Brazil", "Australia", "Kenya"), 2),
        TriviaQuestion("How many colors are in a rainbow?", listOf("Five", "Six", "Seven", "Eight"), 2),
        TriviaQuestion("What do you call a baby frog?", listOf("Cub", "Tadpole", "Pup", "Froglet only"), 1),
        TriviaQuestion("Which gas do plants absorb from the air?", listOf("Oxygen", "Nitrogen", "Carbon dioxide", "Helium"), 2),
        TriviaQuestion("What is the fastest land animal?", listOf("Lion", "Horse", "Cheetah", "Gazelle"), 2),
        TriviaQuestion("How many players from one soccer team are on the field at once?", listOf("Nine", "Ten", "Eleven", "Twelve"), 2),
        TriviaQuestion("Which shape has three sides?", listOf("Square", "Triangle", "Pentagon", "Circle"), 1),
        TriviaQuestion("What is the largest mammal in the world?", listOf("African elephant", "Blue whale", "Giraffe", "Hippo"), 1),
        TriviaQuestion("Which season comes after summer?", listOf("Winter", "Spring", "Autumn", "Monsoon"), 2),
        TriviaQuestion("How many cents are in a dollar?", listOf("50", "100", "25", "200"), 1),
        TriviaQuestion("What do caterpillars turn into?", listOf("Bees", "Butterflies", "Beetles", "Moths only"), 1),
        TriviaQuestion("Which is the longest river in the world?", listOf("Amazon", "Yangtze", "Mississippi", "Nile"), 3),
        TriviaQuestion("What is the freezing point of water in Fahrenheit?", listOf("0 degrees", "32 degrees", "50 degrees", "100 degrees"), 1),
        TriviaQuestion("Which fruit keeps the doctor away, according to the saying?", listOf("Banana", "Orange", "Apple", "Pear"), 2),
        TriviaQuestion("How many strings does a standard guitar have?", listOf("Four", "Five", "Six", "Seven"), 2),
        TriviaQuestion("What is a group of wolves called?", listOf("Herd", "Pack", "Flock", "Swarm"), 1),
        TriviaQuestion("Which metal is liquid at room temperature?", listOf("Iron", "Mercury", "Copper", "Tin"), 1),
        TriviaQuestion("How many wheels does a tricycle have?", listOf("Two", "Three", "Four", "One"), 1),
        TriviaQuestion("Which bird cannot fly but swims in the ocean?", listOf("Ostrich", "Kiwi", "Penguin", "Emu"), 2),
        TriviaQuestion("What is the capital of France?", listOf("London", "Paris", "Rome", "Madrid"), 1),
        TriviaQuestion("How many days are in a leap year?", listOf("365", "366", "364", "367"), 1),
        TriviaQuestion("Which organ pumps blood through the body?", listOf("Liver", "Brain", "Heart", "Lung"), 2),
        TriviaQuestion("What do you call the study of living things?", listOf("Geology", "Biology", "Astronomy", "Chemistry"), 1),
        TriviaQuestion("Which planet is closest to the Sun?", listOf("Venus", "Earth", "Mercury", "Mars"), 2),
        TriviaQuestion("How many continents are there on Earth?", listOf("Five", "Six", "Seven", "Eight"), 2),
        TriviaQuestion("What is the hardest natural substance?", listOf("Gold", "Iron", "Diamond", "Quartz"), 2),
        TriviaQuestion("Which animal has black and white stripes?", listOf("Tiger", "Zebra", "Skunk only", "Panda"), 1),
        TriviaQuestion("In bowling, how many pins are set up?", listOf("Eight", "Nine", "Ten", "Twelve"), 2),
        TriviaQuestion("What is the main language of Brazil?", listOf("Spanish", "Portuguese", "French", "Italian"), 1),
        TriviaQuestion("How many holes are played in a standard round of golf?", listOf("9", "12", "18", "24"), 2),
        TriviaQuestion("Which sense do you use to taste food?", listOf("Sight", "Hearing", "Taste", "Smell"), 2),
        TriviaQuestion("What does a thermometer measure?", listOf("Weight", "Temperature", "Speed", "Pressure"), 1),
        TriviaQuestion("Which tree produces acorns?", listOf("Pine", "Oak", "Maple", "Birch"), 1),
        TriviaQuestion("How many teeth does an adult human usually have?", listOf("28", "30", "32", "36"), 2),
        TriviaQuestion("What is the largest desert in the world?", listOf("Sahara", "Gobi", "Antarctic desert", "Arabian"), 2),
        TriviaQuestion("Which game uses a board with 64 squares and kings and queens?", listOf("Checkers", "Chess", "Backgammon", "Go"), 1),
        TriviaQuestion("What do honeybees collect from flowers?", listOf("Water", "Seeds", "Nectar", "Leaves"), 2),
        TriviaQuestion("How many symphonies did Beethoven compose?", listOf("Five", "Seven", "Nine", "Twelve"), 2),
        TriviaQuestion("Which is the smallest planet in our solar system?", listOf("Mars", "Mercury", "Pluto", "Venus"), 1),
        TriviaQuestion("What is the currency of Japan?", listOf("Won", "Yuan", "Yen", "Ringgit"), 2),
        TriviaQuestion("Which animal is known for building dams?", listOf("Otter", "Beaver", "Muskrat", "Platypus"), 1),
        TriviaQuestion("How many ounces are in a pound?", listOf("12", "14", "16", "20"), 2),
        TriviaQuestion("What is the tallest mountain on Earth?", listOf("K2", "Everest", "Kilimanjaro", "Denali"), 1),
        TriviaQuestion("Which vitamin does sunlight help the body make?", listOf("Vitamin A", "Vitamin C", "Vitamin D", "Vitamin B12"), 2),
        TriviaQuestion("What do you call a house made of ice blocks?", listOf("Yurt", "Igloo", "Tepee", "Cabin"), 1),
        TriviaQuestion("How many edges does a cube have?", listOf("8", "10", "12", "6"), 2),
        TriviaQuestion("Which instrument tells direction using a magnetic needle?", listOf("Barometer", "Compass", "Sextant", "Altimeter"), 1),
    )

    val pictionaryWords: List<String> = listOf(
        "bicycle",
        "birthday cake",
        "lighthouse",
        "snowman",
        "airplane",
        "guitar",
        "elephant",
        "umbrella",
        "campfire",
        "sailboat",
        "windmill",
        "toothbrush",
        "butterfly",
        "volcano",
        "skateboard",
        "pineapple",
        "telescope",
        "octopus",
        "waterfall",
        "hot air balloon",
        "kangaroo",
        "fireworks",
        "treehouse",
        "penguin",
        "tractor",
        "rainbow",
        "scissors",
        "honeybee",
        "castle",
        "swimming pool",
        "banjo",
        "snowflake",
        "dragon",
        "picnic basket",
        "Ferris wheel",
        "whale",
        "mountain cabin",
        "ice cream cone",
        "train",
        "spider web",
        "key and lock",
        "sunflower",
        "helicopter",
        "mermaid",
        "camp tent",
        "violin",
        "dolphin",
        "sandcastle",
        "mailbox",
        "rocket ship",
        "gingerbread house",
        "flamingo",
        "wheelbarrow",
        "accordion",
        "cactus",
        "pirate ship",
        "snow globe",
        "ladder",
        "popcorn",
        "water slide",
    )

    val charadesPrompts: List<String> = listOf(
        "brushing your teeth",
        "riding a horse",
        "playing the piano",
        "fishing",
        "baking a cake",
        "changing a tire",
        "milking a cow",
        "climbing a mountain",
        "playing tennis",
        "washing a dog",
        "building a snowman",
        "flying a kite",
        "singing in the shower",
        "raking leaves",
        "playing video games",
        "tying your shoes",
        "mowing the lawn",
        "painting a wall",
        "blowing out candles",
        "swimming",
        "playing the drums",
        "making a sandwich",
        "riding a roller coaster",
        "shoveling snow",
        "juggling",
        "walking a tightrope",
        "playing basketball",
        "ironing a shirt",
        "planting a garden",
        "rocking a baby",
        "playing the violin",
        "carving a pumpkin",
        "surfing",
        "knitting a sweater",
        "playing chess",
        "blowing bubbles",
        "skipping rope",
        "hammering a nail",
        "playing golf",
        "wrapping a present",
        "doing push-ups",
        "conducting an orchestra",
        "milking a goat",
        "chopping wood",
        "playing the trumpet",
        "feeding chickens",
        "ice skating",
        "shooting a bow and arrow",
        "making pancakes",
        "walking the dog",
        "playing hide and seek",
        "rowing a boat",
        "climbing a tree",
        "playing the harmonica",
        "vacuuming",
        "shooting a basketball free throw",
        "herding sheep",
        "tightening a bolt",
        "playing cards",
        "catching a fish",
    )

    /**
     * The dominoes derived stream, reused: SHA-256 blocks
     * of (gameId || counter u32le), consumed byte by byte,
     * driving a Fisher-Yates shuffle of [0, count). The
     * first [picks] entries are the game's questions /
     * words / prompts, in order.
     */
    fun pickIndices(gameId: ByteArray, count: Int, picks: Int): List<Int> {
        var stream = ByteArray(0)
        var pos = 0
        var counter = 0
        fun nextByte(): Int {
            if (pos >= stream.size) {
                val input = ByteArray(gameId.size + 4)
                gameId.copyInto(input)
                for (i in 0 until 4) {
                    input[gameId.size + i] = (counter shr (8 * i)).toByte()
                }
                stream = Digests.sha256(input)
                pos = 0
                counter += 1
            }
            return stream[pos++].toInt() and 0xff
        }
        val all = MutableList(count) { it }
        if (count > 1) {
            for (i in count - 1 downTo 1) {
                val j = nextByte() % (i + 1)
                val tmp = all[i]
                all[i] = all[j]
                all[j] = tmp
            }
        }
        return all.subList(0, picks.coerceAtMost(count)).toList()
    }
}
