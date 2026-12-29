# Afterfall performance profile

This client dependency index targets Minecraft 1.21.1 and NeoForge 21.1.248. The Afterfall mod itself is built separately. The index contains public Modrinth URLs and exact hashes, no mod binaries. It includes ParCool and Sound Physics Remastered alongside Sodium, Lithium, FerriteCore, ModernFix, ImmediatelyFast and Entity Culling. The client and its integrated server are the tested target.

The hosted workflow verifies the file size, SHA-512 and SHA-1 before staging each dependency. The optimized client runs first, then a clean baseline with just the two shared providers. Both use fresh saves, the same seed and settings, software rendering and a four-chunk view distance. The client checks mod presence and runs the same survival, normal terrain and Backcountry scenarios. The workflow summary compares average FPS, frame times, long frames, integrated TPS and peak sampled Java heap. Lower frame times and fewer long frames are better.

One paired run measures this combination on one runner. It cannot isolate individual mod effects or predict GPU performance. World creation includes warm-up, and second-launch caches can affect loading times.
