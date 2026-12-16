# Message System - Architecture

After refactoring, the message system was split into separate components with clear separation of responsibilities.

## Components

### 1. Message

**File:** `Message.java`
**Responsibility:** Data model for a displayed message

- Stores text, position, creation time, and frozen tick counter
- Provides a method to calculate effective age accounting for freezing

### 2. MessagePosition

**File:** `MessagePosition.java`
**Responsibility:** Position generation for messages

- Generates random positions around the player
- Configures spawn radius and height for messages

### 3. MessageViewDetector

**File:** `MessageViewDetector.java`
**Responsibility:** Player look direction detection

- **NEW LOGIC:** Checks intersection of the look ray with the message plane
- Uses ray-plane intersection instead of checking angle to the center
- **Dynamically computes dimensions** of each message based on its text
- Checks maximum distance for freezing

**Algorithm:**

1. Computes effective message age (accounting for freezing)
2. Computes fall offset (same logic as in `MessageRenderer`)
3. Computes message dimensions from text (as in `MessageRenderer`)
4. Computes the intersection point between the look ray and the message plane
5. Checks whether the intersection point lies within the texture bounds
6. Accounts for message rotation (`yaw`/`pitch`) for accurate positioning

### 4. MessageQueue

**File:** `MessageQueue.java`
**Responsibility:** Message queue management

- Stores messages waiting to be displayed
- Controls the minimum interval between message spawns

### 5. MessageLifecycleManager

**File:** `MessageLifecycleManager.java`
**Responsibility:** Message lifecycle management

- Updates the state of all active messages
- Manages freezing messages when the player looks at them
- Removes expired messages accounting for frozen time

### 6. MessageRenderer

**File:** `MessageRenderer.java`
**Responsibility:** Rendering messages in the world

- Renders text and background panel
- Uses 9-slice technique for the panel
- Applies fall and fade animations

### 7. MessageSpawner

**File:** `MessageSpawner.java`
**Responsibility:** Coordinating the message system

- Creates and manages all components
- Processes new messages from the queue
- Coordinates the message lifecycle

### 8. MessageSystemFactory

**File:** `MessageSystemFactory.java`
**Responsibility:** Factory for creating the message system

- Creates and configures all system components
- Provides a single entry point for creating the system

## Benefits of the New Architecture

1. **Separation of concerns:** Each component owns a single responsibility
2. **Testability:** Components can be tested independently
3. **Extensibility:** Easy to add new features
4. **Readability:** Code is clearer and better structured
5. **Reusability:** Components can be reused across the mod

## Usage

```java
// Create the system via the factory
MessageSpawner messageSpawner = MessageSystemFactory.createMessageSystem();

// Add a message
messageSpawner.setCurrentMessage("Hello, world!");

// Stop the system
messageSpawner.setCurrentMessage("");
```

## Configuration

All settings live in `ModConfig.java`:

- `MESSAGE_LIFETIME_TICKS` - message lifetime
- `MESSAGE_FALL_TICKS` - smooth fade/fall duration
- `ENABLE_FREEZING_ON_VIEW` - enable freezing when looked at
- `MAX_FREEZE_DISTANCE` - maximum distance for freezing

## Freeze Logic Changes (v2.0)

**Old logic (incorrect):**

- Checked the angle between the look direction and the vector to the message center
- Problem: large messages disappeared while looking at them if the angle to the center exceeded the threshold

**New logic (correct):**

- Checks intersection of the look ray with the message plane
- Accounts for the message texture dimensions
- Works accurately for messages of any size
- Removed the view angle setting (no longer needed)

## Pinned Messages (v3.0)

- Right-clicking a message pins it in the world/server.
- Holding right-click drags a pinned message anywhere in front of the player.
- Left-clicking removes only unpinned messages.
- Pinned messages do not expire by timer and do not participate in `follow player`.

### Persistence

- A separate JSON file is created per world/server.
- Stores: text, position (`x/y/z`), rotation (`yaw`/`pitch`), plus author color when available.
- Files are stored in `config/take-your-stream-chat/pinned-messages/`.
